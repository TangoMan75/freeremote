package fr.tangoman.freeremote;

import android.content.Context;
import android.os.Build;
import android.provider.Settings;
import android.util.Base64;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPublicKey;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.Locale;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * Clean-room implementation of the Android TV Remote v2 pairing and remote
 * protocols. The wire format was reconstructed from the protocol's public
 * message definitions.
 */
final class AtvClient {

    interface Listener {
        void onStatus(String message);

        void onPairingCodeRequired();

        void onPairingCodeInvalid();

        void onPaired();

        void onConnected();

        void onDisconnected(String reason);

        /** A local/protocol failure that does not imply the TV is unreachable. */
        void onError();

        /** A transport/connect failure: the TV could not be reached. */
        void onUnreachable();
    }

    private static final int PROTOCOL_VERSION = 2;
    private static final int STATUS_OK = 200;
    private static final int STATUS_BAD_SECRET = 402;
    private static final int HANDSHAKE_TIMEOUT_MS = 7000;

    private static final int MSG_PAIRING_REQUEST = 10;
    private static final int MSG_PAIRING_REQUEST_ACK = 11;
    private static final int MSG_OPTIONS = 20;
    private static final int MSG_CONFIGURATION = 30;
    private static final int MSG_CONFIGURATION_ACK = 31;
    private static final int MSG_SECRET = 40;
    private static final int MSG_SECRET_ACK = 41;

    private static final int MSG_CONFIGURE = 1;
    private static final int MSG_SET_ACTIVE = 2;
    private static final int MSG_PING_REQUEST = 8;
    private static final int MSG_PING_RESPONSE = 9;
    private static final int MSG_KEY_INJECT = 10;
    private static final int MSG_IME_KEY_INJECT = 20;
    private static final int MSG_IME_BATCH_EDIT = 21;
    private static final int MSG_IME_SHOW_REQUEST = 22;
    private static final int MSG_APP_LINK_LAUNCH = 90;

    private final Context context;
    private final String host;
    private final int port;
    private final Listener listener;
    private final SecurePrefs preferences;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final BlockingQueue<String> codeQueue = new LinkedBlockingQueue<>();
    private final Object writeLock = new Object();

    private volatile SSLSocket socket;
    private volatile OutputStream output;
    private volatile boolean closed;
    private volatile boolean connected;
    private volatile X509Certificate serverCertificate;
    private volatile int imeCounter;
    private volatile int imeFieldCounter;

    AtvClient(Context context, String host, int port, Listener listener) {
        this.context = context.getApplicationContext();
        this.host = host;
        this.port = port;
        this.listener = listener;
        this.preferences = new SecurePrefs(context);
    }

    String getHost() {
        return host;
    }

    int getPort() {
        return port;
    }

    boolean isPaired() {
        return preferences.contains(certificateKey());
    }

    boolean isConnected() {
        return connected;
    }

    void forgetPairing() {
        preferences.remove(certificateKey());
    }

    void start() {
        if (closed) {
            return;
        }
        try {
            executor.execute(() -> {
                try {
                    if (isPaired()) {
                        connectRemote();
                    } else {
                        pair();
                    }
                } catch (Exception e) {
                    if (!closed) {
                        if (isTransportFailure(e)) {
                            listener.onUnreachable();
                        } else {
                            listener.onError();
                        }
                    }
                    close();
                }
            });
        } catch (RejectedExecutionException ignored) {
            // The client was closed before it started.
        }
    }

    void provideCode(String code) {
        if (code != null) {
            codeQueue.offer(code.trim().toUpperCase(Locale.ROOT));
        }
    }

    void sendKey(int keyCode, boolean down) {
        if (!connected) {
            return;
        }
        byte[] keyInject = new Proto.Writer()
                .int32(1, keyCode)
                .int32(2, down ? 1 : 2)
                .toByteArray();
        byte[] message = new Proto.Writer()
                .message(MSG_KEY_INJECT, keyInject)
                .toByteArray();
        send(message);
    }

    void sendAppLink(String url) {
        if (!connected) {
            return;
        }
        byte[] request = new Proto.Writer().string(1, url).toByteArray();
        byte[] message = new Proto.Writer().message(MSG_APP_LINK_LAUNCH, request).toByteArray();
        send(message);
    }

    /**
     * Injects text through the Android TV input-method bridge.
     *
     * <p>The TV sends the current IME and field counters in its
     * {@code RemoteImeKeyInject} and {@code RemoteImeShowRequest} messages.
     * They are echoed back in the batch edit so the TV applies the text to the
     * focused field.</p>
     */
    boolean sendText(String text) {
        if (!connected || text == null || text.isEmpty()) {
            return false;
        }
        int length = text.length();
        byte[] imeObject = new Proto.Writer()
                .int32(1, length)
                .int32(2, length)
                .string(3, text)
                .toByteArray();
        byte[] editInfo = new Proto.Writer()
                .int32(1, 1)
                .message(2, imeObject)
                .toByteArray();
        byte[] batchEdit = new Proto.Writer()
                .int32(1, imeCounter)
                .int32(2, imeFieldCounter)
                .message(3, editInfo)
                .toByteArray();
        send(new Proto.Writer()
                .message(MSG_IME_BATCH_EDIT, batchEdit)
                .toByteArray());
        return true;
    }

    void close() {
        closed = true;
        connected = false;
        closeSocket();
        executor.shutdownNow();
    }

    private void pair() throws Exception {
        listener.onStatus(context.getString(R.string.atv_connecting_pairing));
        SSLContext sslContext = pairingContext();
        SSLSocket sslSocket = (SSLSocket) sslContext.getSocketFactory().createSocket();
        socket = sslSocket;
        sslSocket.connect(new InetSocketAddress(host, port + 1), HANDSHAKE_TIMEOUT_MS);
        sslSocket.setUseClientMode(true);
        sslSocket.setNeedClientAuth(true);
        sslSocket.setSoTimeout(HANDSHAKE_TIMEOUT_MS);
        sslSocket.startHandshake();
        sslSocket.setSoTimeout(0);

        Certificate[] peerCertificates = sslSocket.getSession().getPeerCertificates();
        if (peerCertificates == null || peerCertificates.length != 1
                || !(peerCertificates[0] instanceof X509Certificate)) {
            throw new IOException(context.getString(R.string.atv_certificate_unusable));
        }
        serverCertificate = (X509Certificate) peerCertificates[0];

        InputStream input = sslSocket.getInputStream();
        output = sslSocket.getOutputStream();

        send(pairingMessage(MSG_PAIRING_REQUEST, pairingRequestMessage()));
        listener.onStatus(context.getString(R.string.atv_pairing_handshake));

        while (!closed) {
            byte[] data = Proto.readDelimited(input);
            if (data == null) {
                throw new IOException(context.getString(R.string.atv_pairing_closed));
            }
            Proto.Msg message = Proto.parse(data);
            int status = message.getInt(2, 0);
            if (status == STATUS_BAD_SECRET) {
                listener.onPairingCodeInvalid();
                continue;
            }
            if (status != 0 && status != STATUS_OK) {
                throw new IOException(context.getString(
                        R.string.atv_pairing_failed_status, status));
            }

            if (message.has(MSG_PAIRING_REQUEST_ACK)) {
                send(pairingMessage(MSG_OPTIONS, optionsMessage()));
            } else if (message.has(MSG_OPTIONS)) {
                Proto.Msg options = message.getMessage(MSG_OPTIONS);
                if (options == null || options.getInt(3, 0) != 1
                        || !hasHexEncoding(options.getMessages(2))) {
                    throw new IOException(context.getString(
                            R.string.atv_pairing_options_unsupported));
                }
                send(pairingMessage(MSG_CONFIGURATION, configurationMessage()));
            } else if (message.has(MSG_CONFIGURATION_ACK)) {
                if (!askForCode()) {
                    throw new IOException(context.getString(R.string.atv_pairing_cancelled));
                }
                send(pairingMessage(MSG_SECRET, secretMessage(lastAlpha)));
            } else if (message.has(MSG_SECRET_ACK)) {
                if (!saveServerCertificate(serverCertificate)) {
                    throw new IOException(
                            context.getString(R.string.atv_pairing_data_missing));
                }
                closeSocket();
                listener.onPaired();
                connectRemote();
                return;
            }
        }
        throw new IOException(context.getString(R.string.atv_pairing_cancelled));
    }

    private byte[] lastAlpha;

    private boolean askForCode() throws InterruptedException {
        while (!closed) {
            listener.onPairingCodeRequired();
            String code = codeQueue.take();
            if (code.length() != 6) {
                listener.onPairingCodeInvalid();
                continue;
            }
            byte[] bytes;
            try {
                bytes = hexToBytes(code);
            } catch (IllegalArgumentException e) {
                listener.onPairingCodeInvalid();
                continue;
            }
            byte[] alpha = computeAlpha(new byte[]{bytes[1], bytes[2]});
            if (alpha != null && (alpha[0] & 0xFF) == (bytes[0] & 0xFF)) {
                lastAlpha = alpha;
                return true;
            }
            listener.onPairingCodeInvalid();
        }
        return false;
    }

    private void connectRemote() throws Exception {
        X509Certificate pinned = loadServerCertificate();
        if (pinned == null) {
            throw new IOException(context.getString(R.string.atv_pairing_data_missing));
        }

        listener.onStatus(context.getString(R.string.atv_connecting_remote));
        SSLContext sslContext = pinnedContext(pinned);
        SSLSocket sslSocket = (SSLSocket) sslContext.getSocketFactory().createSocket();
        socket = sslSocket;
        sslSocket.connect(new InetSocketAddress(host, port), HANDSHAKE_TIMEOUT_MS);
        sslSocket.setUseClientMode(true);
        sslSocket.setNeedClientAuth(true);
        sslSocket.setSoTimeout(HANDSHAKE_TIMEOUT_MS);
        sslSocket.startHandshake();
        sslSocket.setSoTimeout(0);

        InputStream input = sslSocket.getInputStream();
        output = sslSocket.getOutputStream();
        imeCounter = 0;
        imeFieldCounter = 0;
        connected = true;
        listener.onConnected();

        while (!closed && connected) {
            byte[] data = Proto.readDelimited(input);
            if (data == null) {
                break;
            }
            Proto.Msg message = Proto.parse(data);
            if (message.has(MSG_CONFIGURE)) {
                send(configureMessage());
            } else if (message.has(MSG_SET_ACTIVE)) {
                Proto.Msg active = message.getMessage(MSG_SET_ACTIVE);
                int value = active == null ? 622 : active.getInt(1, 622);
                send(new Proto.Writer()
                        .message(MSG_SET_ACTIVE, new Proto.Writer().int32(1, value).toByteArray())
                        .toByteArray());
            } else if (message.has(MSG_PING_REQUEST)) {
                Proto.Msg ping = message.getMessage(MSG_PING_REQUEST);
                int value = ping == null ? 0 : ping.getInt(1, 0);
                send(new Proto.Writer()
                        .message(MSG_PING_RESPONSE,
                                new Proto.Writer().int32(1, value).toByteArray())
                        .toByteArray());
            } else if (message.has(MSG_IME_KEY_INJECT)) {
                readImeKeyInject(message.getMessage(MSG_IME_KEY_INJECT));
            } else if (message.has(MSG_IME_SHOW_REQUEST)) {
                Proto.Msg show = message.getMessage(MSG_IME_SHOW_REQUEST);
                Proto.Msg field = show == null ? null : show.getMessage(2);
                if (field != null) {
                    imeFieldCounter = field.getInt(1, imeFieldCounter);
                }
            } else if (message.has(MSG_IME_BATCH_EDIT)) {
                Proto.Msg batch = message.getMessage(MSG_IME_BATCH_EDIT);
                if (batch != null) {
                    if (imeCounter == 0) {
                        imeCounter = batch.getInt(1, imeCounter);
                    }
                    if (imeFieldCounter == 0) {
                        imeFieldCounter = batch.getInt(2, imeFieldCounter);
                    }
                }
            }
        }
        connected = false;
        closeSocket();
        if (!closed) {
            listener.onDisconnected(context.getString(R.string.atv_remote_closed));
        }
    }

    private void readImeKeyInject(Proto.Msg inject) {
        if (inject == null) {
            return;
        }
        Proto.Msg appInfo = inject.getMessage(1);
        if (appInfo != null) {
            imeCounter = appInfo.getInt(1, imeCounter);
        }
        Proto.Msg field = inject.getMessage(2);
        if (field != null) {
            imeFieldCounter = field.getInt(1, imeFieldCounter);
        }
    }

    private SSLContext pairingContext() throws Exception {
        // The pairing handshake deliberately accepts the TV's self-signed
        // certificate so the pairing code can bind the two public keys. After
        // SECRET_ACK the server certificate is pinned and all later connections
        // use pinnedContext().
        TrustManager trustAll = new X509TrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType) {
            }

            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType) {
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        };
        SSLContext sslContext = SSLContext.getInstance("TLS");
        sslContext.init(ClientIdentity.keyManagers(context),
                new TrustManager[]{trustAll}, new SecureRandom());
        return sslContext;
    }

    private SSLContext pinnedContext(X509Certificate pinned) throws Exception {
        KeyStore trustStore = KeyStore.getInstance(KeyStore.getDefaultType());
        trustStore.load(null, null);
        trustStore.setCertificateEntry("tv", pinned);
        TrustManagerFactory factory = TrustManagerFactory.getInstance(
                TrustManagerFactory.getDefaultAlgorithm());
        factory.init(trustStore);
        SSLContext sslContext = SSLContext.getInstance("TLS");
        sslContext.init(ClientIdentity.keyManagers(context), factory.getTrustManagers(),
                new SecureRandom());
        return sslContext;
    }

    private byte[] pairingMessage(int field, byte[] request) {
        return new Proto.Writer()
                .int32(1, PROTOCOL_VERSION)
                .int32(2, STATUS_OK)
                .message(field, request)
                .toByteArray();
    }

    private byte[] pairingRequestMessage() {
        String deviceName = Settings.Global.getString(
                context.getContentResolver(), "device_name");
        if (deviceName == null || deviceName.isEmpty()) {
            deviceName = Build.MODEL;
        }
        return new Proto.Writer()
                .string(1, context.getPackageName())
                .string(2, deviceName)
                .toByteArray();
    }

    private byte[] optionsMessage() {
        byte[] encoding = new Proto.Writer()
                .int32(1, 3) // ENCODING_TYPE_HEXADECIMAL
                .int32(2, 6)
                .toByteArray();
        return new Proto.Writer()
                .message(1, encoding) // input_encodings
                .int32(3, 1)          // ROLE_TYPE_INPUT
                .toByteArray();
    }

    private byte[] configurationMessage() {
        byte[] encoding = new Proto.Writer()
                .int32(1, 3)
                .int32(2, 6)
                .toByteArray();
        return new Proto.Writer()
                .message(1, encoding) // encoding
                .int32(2, 1)          // ROLE_TYPE_INPUT
                .toByteArray();
    }

    private byte[] secretMessage(byte[] alpha) {
        return new Proto.Writer().bytes(1, alpha).toByteArray();
    }

    private byte[] configureMessage() {
        byte[] deviceInfo = new Proto.Writer()
                .string(1, Build.MODEL)
                .string(2, Build.MANUFACTURER)
                .int32(3, 1)
                .string(4, Build.VERSION.RELEASE)
                .string(5, context.getPackageName())
                .string(6, appVersion())
                .toByteArray();
        byte[] configure = new Proto.Writer()
                .int32(1, 622)
                .message(2, deviceInfo)
                .toByteArray();
        return new Proto.Writer().message(MSG_CONFIGURE, configure).toByteArray();
    }

    private boolean hasHexEncoding(List<Proto.Msg> encodings) {
        for (Proto.Msg encoding : encodings) {
            if (encoding.getInt(1, 0) == 3 && encoding.getInt(2, 0) == 6) {
                return true;
            }
        }
        return false;
    }

    private byte[] computeAlpha(byte[] nonce) {
        try {
            RSAPublicKey client = (RSAPublicKey) ClientIdentity.certificate(context).getPublicKey();
            RSAPublicKey server = (RSAPublicKey) serverCertificate.getPublicKey();
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(trimLeadingZeros(client.getModulus().toByteArray()));
            digest.update(trimLeadingZeros(client.getPublicExponent().toByteArray()));
            digest.update(trimLeadingZeros(server.getModulus().toByteArray()));
            digest.update(trimLeadingZeros(server.getPublicExponent().toByteArray()));
            digest.update(nonce);
            return digest.digest();
        } catch (Exception e) {
            listener.onError();
            return null;
        }
    }

    private static byte[] trimLeadingZeros(byte[] value) {
        int start = 0;
        while (start < value.length && value[start] == 0) {
            start++;
        }
        if (start == 0) {
            return value;
        }
        byte[] result = new byte[value.length - start];
        System.arraycopy(value, start, result, 0, result.length);
        return result;
    }

    private byte[] hexToBytes(String hex) {
        if (hex.length() != 6) {
            throw new IllegalArgumentException(
                    context.getString(R.string.atv_code_length));
        }
        byte[] result = new byte[3];
        for (int i = 0; i < 3; i++) {
            int hi = Character.digit(hex.charAt(i * 2), 16);
            int lo = Character.digit(hex.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) {
                throw new IllegalArgumentException(
                        context.getString(R.string.atv_code_hex));
            }
            result[i] = (byte) ((hi << 4) | lo);
        }
        return result;
    }

    private void send(byte[] message) {
        OutputStream stream = output;
        if (stream == null) {
            return;
        }
        synchronized (writeLock) {
            try {
                Proto.writeDelimited(stream, message);
            } catch (IOException e) {
                if (!closed) {
                    listener.onUnreachable();
                }
                connected = false;
                closeSocket();
            }
        }
    }

    private String certificateKey() {
        return "atv_cert_" + host.replace(':', '_') + "_" + port;
    }

    private boolean saveServerCertificate(X509Certificate certificate) {
        try {
            return preferences.putStringSync(certificateKey(),
                    Base64.encodeToString(certificate.getEncoded(), Base64.NO_WRAP));
        } catch (Exception ignored) {
            return false;
        }
    }

    private X509Certificate loadServerCertificate() {
        String encoded = preferences.getString(certificateKey(), null);
        if (encoded == null) {
            return null;
        }
        try {
            CertificateFactory factory = CertificateFactory.getInstance("X.509");
            return (X509Certificate) factory.generateCertificate(
                    new ByteArrayInputStream(Base64.decode(encoded, Base64.NO_WRAP)));
        } catch (Exception e) {
            return null;
        }
    }

    private void closeSocket() {
        SSLSocket current = socket;
        socket = null;
        output = null;
        if (current != null) {
            try {
                current.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static boolean isTransportFailure(Exception e) {
        return e instanceof SocketException
                || e instanceof SocketTimeoutException
                || e instanceof UnknownHostException
                || e instanceof SSLException;
    }

    /** Reads the installed versionName so protocol payloads cannot drift. */
    private String appVersion() {
        try {
            String version = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0).versionName;
            return version == null ? "" : version;
        } catch (Exception ignored) {
            return "";
        }
    }
}
