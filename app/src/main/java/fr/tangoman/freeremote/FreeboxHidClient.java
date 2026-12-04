package fr.tangoman.freeremote;

import android.content.Context;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Client for the Freebox Player network HID protocol.
 *
 * <p>The Freebox Player advertises {@code _hid._udp} over mDNS and accepts
 * input reports over a small reliable-UDP transport. This client registers a
 * virtual HID device with the reports expected by the player, then sends
 * keyboard, consumer-control, desktop, Unicode and relative mouse reports.</p>
 *
 * <p>This is a Java port of the {@code remotefreebox} HID client used by
 * {@code remotefreebox-gui}. The RUDP handshake, Foils HID device descriptor
 * and report layout follow that reference implementation, while the key table
 * follows the Freebox Player SDK codes.</p>
 */
final class FreeboxHidClient {

    interface Listener {
        void onStatus(String message);

        void onReady();

        /**
         * Reports whether the player has opened the HID remote. The transport
         * can be ready while the player is still waiting to take control.
         */
        void onPlayerState(boolean open);

        /**
         * Reports that the player could not be reached, for example when the
         * connection attempt got no answer or the transport became unusable.
         * No error text is surfaced: the owner disconnects and exposes the
         * device as unreachable.
         */
        void onUnreachable();

        /**
         * Reports a lost connection.
         *
         * <p>{@code reason} is {@code null} when the peer stopped responding.
         * The owner should then only update its connection state and must not
         * repeat that state in its detail text.</p>
         */
        void onDisconnected(String reason);
    }

    private static final String NO_ANSWER = "Freebox Player did not answer";

    private static final int CMD_NOOP = 0;
    private static final int CMD_CLOSE = 1;
    private static final int CMD_CONN_REQ = 2;
    private static final int CMD_CONN_RSP = 3;
    private static final int CMD_PING = 4;
    private static final int CMD_PONG = 5;
    private static final int CMD_APP = 0x10;

    private static final int OPT_RELIABLE = 1;
    private static final int OPT_ACK = 2;
    private static final int OPT_RETRANSMITTED = 4;

    private static final int FOILS_DEVICE_NEW = 0;
    private static final int FOILS_DEVICE_DROPPED = 1;
    private static final int FOILS_DEVICE_OPEN = 2;
    private static final int FOILS_DEVICE_CLOSE = 3;
    private static final int FOILS_DATA = 5;
    private static final int FOILS_FEATURE_SOLLICIT = 8;

    private static final int STATE_NEW = 0;
    private static final int STATE_CONNECTING = 1;
    private static final int STATE_CONNECTED = 2;
    private static final int STATE_CLOSED = 3;

    private static final int REPORT_UNICODE = 1;
    private static final int REPORT_KEYBOARD = 2;
    private static final int REPORT_CONSUMER = 3;
    private static final int REPORT_DESKTOP = 4;
    private static final int REPORT_MOUSE = 5;

    private static final int DEVICE_NAME_LENGTH = 64;
    private static final int DEVICE_SERIAL_LENGTH = 32;
    private static final int DEVICE_DESCRIPTOR_OFFSET = 112;
    private static final int DEVICE_VERSION = 0x100;

    private static final int INITIAL_RTO_MS = 300;
    private static final int MAX_RTO_MS = 3000;
    private static final int MAX_RETRANSMIT_ATTEMPTS = 8;
    private static final long KEEPALIVE_INTERVAL_MS = 4000;
    private static final long PEER_TIMEOUT_MS = 15000;

    /**
     * How long a key stays pressed before its release report. The reference
     * foils_hid client holds every key for 100 ms, and some Player actions
     * (app-launch and picture-in-picture keys in particular) ignore reports
     * that are released in the same instant.
     */
    private static final long KEY_HOLD_MS = 100;

    /**
     * Report descriptor with one Unicode report, one keyboard report, one
     * consumer-control report, one desktop/system-control report and one
     * relative mouse report.
     *
     * <p>The report IDs and layout match {@code fbx_descriptor.py} in the
     * {@code remotefreebox} reference client. The mouse collection follows the
     * {@code mouse.c} example shipped with Free's {@code foils_hid} library.</p>
     */
    private static final byte[] REPORT_DESCRIPTOR = hex(
            // Report 1: Unicode, one 32-bit code point.
            "05010906a1018501051008950175201427ffffff8162c0"
                    // Report 2: Keyboard, one 8-bit usage code.
                    + "a101850295017508150026ff00050719002aff0080c0"
                    // Report 3: Consumer control, one 16-bit usage code.
                    // The declared range is widened to 0x0fb0 so the vendor
                    // app-launch usages (0xf01..0xf0b) remain valid.
                    + "050c0901a10185039501751019002ab00f150026b00f80c0"
                    // Report 4: Desktop / system control, four boolean bits
                    // (System Power Down, Sleep, Wake Up, Context Menu).
                    // The layout matches the reference foils_hid client. The
                    // Menu key is not part of this report: the player expects
                    // the Consumer Menu usage (0x40) instead, even though the
                    // current SDK page documents System App Menu (0x86).
                    + "05010a8000a1018504750195041a81002a84008102750195048101c0"
                    // Report 5: Relative mouse, buttons + X/Y/wheel.
                    + "05010902a101850505091901290315002501750195038102"
                    + "75059501810105010930093109381581257f750895038106c0");

    // Freebox Player key table. See https://dev.freebox.fr/sdk/freebox_player_codes.html
    private static final Map<String, HidKey> KEYS = new HashMap<>();

    static {
        put("power", REPORT_CONSUMER, 0x30, 16);
        put("av", REPORT_CONSUMER, 0x63, 16);
        put("mute", REPORT_CONSUMER, 0xe2, 16);
        put("back", REPORT_CONSUMER, 0x204, 16);
        put("free", REPORT_CONSUMER, 0x18f, 16);
        put("home", REPORT_CONSUMER, 0x18f, 16);
        put("up", REPORT_KEYBOARD, 0x52, 8);
        put("down", REPORT_KEYBOARD, 0x51, 8);
        put("left", REPORT_KEYBOARD, 0x50, 8);
        put("right", REPORT_KEYBOARD, 0x4f, 8);
        put("ok", REPORT_KEYBOARD, 0x28, 8);
        put("vol_dec", REPORT_CONSUMER, 0xea, 16);
        put("vol_inc", REPORT_CONSUMER, 0xe9, 16);
        put("prgm_dec", REPORT_CONSUMER, 0x9d, 16);
        put("prgm_inc", REPORT_CONSUMER, 0x9c, 16);
        put("play", REPORT_CONSUMER, 0xb0, 16);
        put("play_pause", REPORT_CONSUMER, 0xcd, 16);
        put("play_only", REPORT_CONSUMER, 0xb0, 16);
        put("pause", REPORT_CONSUMER, 0xb1, 16);
        put("stop", REPORT_CONSUMER, 0xb7, 16);
        put("bwd", REPORT_CONSUMER, 0xb4, 16);
        put("fwd", REPORT_CONSUMER, 0xb3, 16);
        put("rec", REPORT_CONSUMER, 0xb2, 16);
        put("prev_track", REPORT_CONSUMER, 0xb6, 16);
        put("next_track", REPORT_CONSUMER, 0xb5, 16);
        put("eject", REPORT_CONSUMER, 0xb8, 16);
        put("random", REPORT_CONSUMER, 0xb9, 16);
        put("menu", REPORT_CONSUMER, 0x40, 16);
        put("settings", REPORT_CONSUMER, 0x40, 16);
        put("context_menu", REPORT_DESKTOP, 0x08, 8);
        put("info", REPORT_CONSUMER, 0x209, 16);
        put("search", REPORT_CONSUMER, 0x221, 16);
        put("zoom_in", REPORT_CONSUMER, 0x22d, 16);
        put("zoom_out", REPORT_CONSUMER, 0x22e, 16);
        put("voice", REPORT_CONSUMER, 0xcf, 16);
        put("debug", REPORT_CONSUMER, 0x60, 16);
        put("stream_debug", REPORT_CONSUMER, 0x60, 16);
        put("browser_back", REPORT_CONSUMER, 0x224, 16);
        put("browser_forward", REPORT_CONSUMER, 0x225, 16);
        put("browser_stop", REPORT_CONSUMER, 0x226, 16);
        put("browser_refresh", REPORT_CONSUMER, 0x227, 16);
        put("video_track", REPORT_CONSUMER, 0x171, 16);
        put("audio_track", REPORT_CONSUMER, 0x173, 16);
        put("subtitle_track", REPORT_CONSUMER, 0x175, 16);
        put("internet_browser", REPORT_CONSUMER, 0x196, 16);
        put("audio_browser", REPORT_CONSUMER, 0x1b7, 16);
        put("app_tv", REPORT_CONSUMER, 0xf01, 16);
        put("app_replay", REPORT_CONSUMER, 0xf02, 16);
        put("app_videoclub", REPORT_CONSUMER, 0xf03, 16);
        put("app_guide", REPORT_CONSUMER, 0xf04, 16);
        put("app_records", REPORT_CONSUMER, 0xf05, 16);
        put("app_files", REPORT_CONSUMER, 0xf06, 16);
        put("app_youtube", REPORT_CONSUMER, 0xf07, 16);
        put("app_radios", REPORT_CONSUMER, 0xf08, 16);
        put("app_canal_vod", REPORT_CONSUMER, 0xf09, 16);
        put("app_pip", REPORT_CONSUMER, 0xf0a, 16);
        put("app_netflix", REPORT_CONSUMER, 0xf0b, 16);
        put("sleep", REPORT_DESKTOP, 0x02, 8);
        put("wakeup", REPORT_DESKTOP, 0x04, 8);
        put("power_kbd", REPORT_KEYBOARD, 0x66, 8);
        put("home_keyboard", REPORT_KEYBOARD, 0x4a, 8);
        put("insert", REPORT_KEYBOARD, 0x49, 8);
        put("delete", REPORT_KEYBOARD, 0x4c, 8);
        put("end", REPORT_KEYBOARD, 0x4d, 8);
        put("tab", REPORT_KEYBOARD, 0x2b, 8);
        put("backspace", REPORT_KEYBOARD, 0x2a, 8);
        put("0", REPORT_KEYBOARD, 0x62, 8);
        put("1", REPORT_KEYBOARD, 0x59, 8);
        put("2", REPORT_KEYBOARD, 0x5a, 8);
        put("3", REPORT_KEYBOARD, 0x5b, 8);
        put("4", REPORT_KEYBOARD, 0x5c, 8);
        put("5", REPORT_KEYBOARD, 0x5d, 8);
        put("6", REPORT_KEYBOARD, 0x5e, 8);
        put("7", REPORT_KEYBOARD, 0x5f, 8);
        put("8", REPORT_KEYBOARD, 0x60, 8);
        put("9", REPORT_KEYBOARD, 0x61, 8);
    }

    private final String host;
    private final int port;
    private final Listener listener;
    private final Context context;
    private final SecureRandom random = new SecureRandom();
    private final Object lock = new Object();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor();
    private final Map<Integer, PendingPacket> pending = new HashMap<>();
    private final Set<Integer> keyReleasePending = new HashSet<>();
    private final Map<Integer, Integer> keyReleaseBits = new HashMap<>();
    private final Map<Integer, Integer> keyReleaseTokens = new HashMap<>();

    private volatile DatagramSocket socket;
    private volatile boolean closed;
    private volatile boolean started;
    private volatile int state = STATE_NEW;
    private volatile boolean deviceOpen;
    private volatile CountDownLatch connectedLatch;
    private volatile long lastReceivedAt = System.currentTimeMillis();
    private volatile long lastSentAt = System.currentTimeMillis();

    private int inSeqReliable = 0xffff;
    private int inSeqUnreliable;
    private int outSeqReliable;
    private int outSeqUnreliable;
    private int outSeqAcked;

    FreeboxHidClient(Context context, String host, int port, Listener listener) {
        this.context = context.getApplicationContext();
        this.host = host;
        this.port = port;
        this.listener = listener;
    }

    void start() {
        synchronized (lock) {
            if (started || closed) {
                return;
            }
            started = true;
        }
        try {
            scheduler.scheduleWithFixedDelay(this::keepAlive, 1000, 1000,
                    TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException ignored) {
            // The client was closed before it started.
        }
        try {
            executor.execute(this::connectAndRegister);
        } catch (RejectedExecutionException ignored) {
            // The client was closed between the flag check and the submission.
        }
    }

    boolean isConnected() {
        return state == STATE_CONNECTED;
    }

    /** Used by the catalog test to catch a renamed or missing HID key. */
    static boolean hasKey(String keyName) {
        return keyName != null && KEYS.containsKey(keyName);
    }

    boolean sendKey(String keyName) {
        HidKey key = KEYS.get(keyName);
        if (key == null) {
            return false;
        }
        synchronized (lock) {
            if (closed || state != STATE_CONNECTED) {
                return false;
            }
            flushKeyReleaseLocked(key.report);
            sendReliableLocked(CMD_APP + FOILS_DATA,
                    commandPayload(key.report, key.code, key.bits));
            holdKeyLocked(key);
        }
        return true;
    }

    /**
     * Sends text through the Unicode report, one code point at a time.
     */
    boolean sendText(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        synchronized (lock) {
            if (closed || state != STATE_CONNECTED) {
                return false;
            }
            for (int offset = 0; offset < text.length(); ) {
                int codePoint = text.codePointAt(offset);
                offset += Character.charCount(codePoint);
                sendReliableLocked(CMD_APP + FOILS_DATA,
                        commandPayload(REPORT_UNICODE, codePoint, 32));
                sendReliableLocked(CMD_APP + FOILS_DATA,
                        commandPayload(REPORT_UNICODE, 0, 32));
            }
        }
        return true;
    }

    /**
     * Moves the player pointer by a relative amount.
     */
    boolean sendMouseMove(int dx, int dy) {
        return sendMouse(0, dx, dy, 0);
    }

    /**
     * Sends a left click. The helper sends the pressed report followed by the
     * release report, so the button cannot stay stuck down.
     */
    boolean sendMouseClick() {
        return sendMouse(1, 0, 0, 0);
    }

    private boolean sendMouse(int buttons, int dx, int dy, int wheel) {
        synchronized (lock) {
            if (closed || state != STATE_CONNECTED) {
                return false;
            }
            int code = (buttons & 0xff)
                    | ((clampMouse(dx) & 0xff) << 8)
                    | ((clampMouse(dy) & 0xff) << 16)
                    | ((clampMouse(wheel) & 0xff) << 24);
            sendCommandLocked(REPORT_MOUSE, code, 32);
        }
        return true;
    }

    void close() {
        DatagramSocket current;
        synchronized (lock) {
            if (closed) {
                return;
            }
            if (deviceOpen && socket != null) {
                sendDeviceDroppedLocked();
            }
            closed = true;
            state = STATE_CLOSED;
            pending.clear();
            keyReleasePending.clear();
            keyReleaseBits.clear();
            keyReleaseTokens.clear();
            current = socket;
            socket = null;
        }
        if (current != null) {
            current.close();
        }
        scheduler.shutdownNow();
        executor.shutdownNow();
    }

    private void connectAndRegister() {
        try {
            DatagramSocket created = new DatagramSocket();
            created.connect(new InetSocketAddress(InetAddress.getByName(host), port));
            created.setSoTimeout(1000);
            socket = created;

            Thread receiver = new Thread(this::receiveLoop, "FreeboxHidReceiver");
            receiver.setDaemon(true);
            receiver.start();

            listener.onStatus(context.getString(R.string.hid_connecting));

            CountDownLatch latch;
            long now = System.currentTimeMillis();
            synchronized (lock) {
                state = STATE_CONNECTING;
                inSeqReliable = 0xffff;
                inSeqUnreliable = 0;
                outSeqReliable = random.nextInt(0x10000);
                outSeqUnreliable = 0;
                outSeqAcked = outSeqReliable;
                lastReceivedAt = now;
                lastSentAt = now;
                connectedLatch = new CountDownLatch(1);
                latch = connectedLatch;
                sendConnectRequestLocked();
            }

            if (!latch.await(6, TimeUnit.SECONDS)) {
                throw new IOException(NO_ANSWER);
            }
            if (closed) {
                return;
            }

            listener.onStatus(context.getString(R.string.hid_registering));
            synchronized (lock) {
                sendDeviceNewLocked();
            }

            // The reference client considers the remote usable as soon as the
            // device is registered. DEVICE_OPEN and GRAB can arrive later, when
            // the player actually takes control of the HID device, so do not
            // fail the connection if they are still pending here.
            long deadline = System.currentTimeMillis() + 2000;
            boolean open = false;
            while (!closed && System.currentTimeMillis() < deadline) {
                synchronized (lock) {
                    open = deviceOpen;
                }
                if (open) {
                    break;
                }
                Thread.sleep(50);
            }

            if (closed) {
                return;
            }
            synchronized (lock) {
                open = deviceOpen;
            }

            listener.onReady();
            listener.onPlayerState(open);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
            if (!closed) {
                // This catch covers every connection-setup failure, including
                // the "No answer from the Freebox Player" timeout. Do not send
                // the raw exception text to the UI.
                listener.onUnreachable();
            }
            close();
        }
    }

    private void receiveLoop() {
        DatagramSocket current = socket;
        while (!closed && current != null) {
            byte[] buffer = new byte[4096];
            DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
            try {
                current.receive(packet);
            } catch (SocketTimeoutException e) {
                continue;
            } catch (IOException e) {
                if (!closed) {
                    listener.onDisconnected(context.getString(R.string.status_connection_lost));
                }
                return;
            }
            try {
                handlePacket(packet.getData(), packet.getLength());
            } catch (RuntimeException e) {
                // A malformed packet leaves the session unusable: report the
                // player as unreachable and close instead of continuing on a
                // half-valid transport.
                if (!closed) {
                    listener.onUnreachable();
                }
                close();
                return;
            }
        }
    }

    private void keepAlive() {
        boolean timedOut = false;
        synchronized (lock) {
            if (closed || state != STATE_CONNECTED) {
                return;
            }
            long now = System.currentTimeMillis();
            if (now - lastReceivedAt > PEER_TIMEOUT_MS) {
                timedOut = true;
            } else if (now - lastSentAt >= KEEPALIVE_INTERVAL_MS) {
                sendPingLocked(now);
            }
        }
        if (timedOut) {
            // A timeout only changes the connection state: the status bar
            // already shows "disconnected", so no detail reason is passed.
            listener.onDisconnected(null);
            close();
        }
    }

    private void handlePacket(byte[] data, int length) {
        if (length < 8) {
            return;
        }
        lastReceivedAt = System.currentTimeMillis();

        int command = data[0] & 0xff;
        int options = data[1] & 0xff;
        int reliableAck = readShort(data, 2);
        int reliable = readShort(data, 4);
        int unreliable = readShort(data, 6);
        byte[] payload = Arrays.copyOfRange(data, 8, length);

        if ((options & OPT_ACK) != 0) {
            handleAck(reliableAck);
        }

        String packetState;
        synchronized (lock) {
            if ((options & OPT_RELIABLE) != 0) {
                if (inSeqReliable == reliable) {
                    packetState = "retransmitted";
                } else if (((inSeqReliable + 1) & 0xffff) != reliable) {
                    packetState = "unsequenced";
                } else {
                    inSeqReliable = reliable;
                    inSeqUnreliable = 0;
                    packetState = "sequenced";
                }
            } else if (inSeqReliable != reliable) {
                packetState = "unsequenced";
            } else {
                int delta = (unreliable - inSeqUnreliable) & 0xffff;
                if (delta == 0 || delta > 0x8000) {
                    packetState = "unsequenced";
                } else {
                    inSeqUnreliable = unreliable;
                    packetState = "sequenced";
                }
            }

            if (state == STATE_CONNECTING && command == CMD_CONN_RSP) {
                inSeqReliable = reliable;
                state = STATE_CONNECTED;
                lastReceivedAt = System.currentTimeMillis();
                lastSentAt = lastReceivedAt;
                CountDownLatch latch = connectedLatch;
                if (latch != null) {
                    latch.countDown();
                }
                packetState = "connected";
            }
        }

        if ("sequenced".equals(packetState)) {
            if (command == CMD_CLOSE) {
                listener.onDisconnected(context.getString(R.string.hid_player_closed_connection));
                close();
            } else if (command == CMD_PING) {
                synchronized (lock) {
                    if (state == STATE_CONNECTED) {
                        sendUnreliableLocked(CMD_PONG, false, payload);
                    }
                }
            } else if (command == CMD_PONG) {
                // Receiving the PONG already refreshed lastReceivedAt.
            } else if (command >= CMD_APP) {
                handleApp(command - CMD_APP, payload);
            }
        }

        if ((options & OPT_RELIABLE) != 0) {
            synchronized (lock) {
                if (!closed) {
                    sendAcknowledgementLocked();
                }
            }
        }
    }

    private void handleApp(int command, byte[] payload) {
        if (payload.length < 8) {
            return;
        }
        switch (command) {
            case FOILS_DEVICE_OPEN:
                synchronized (lock) {
                    deviceOpen = true;
                }
                listener.onPlayerState(true);
                break;
            case FOILS_DEVICE_CLOSE:
                synchronized (lock) {
                    deviceOpen = false;
                }
                listener.onDisconnected(context.getString(R.string.hid_player_closed_remote));
                close();
                break;
            case FOILS_FEATURE_SOLLICIT:
                // This client does not expose escrowed feature reports.
                break;
            default:
                // FOILS_GRAB and FOILS_RELEASE are ignored: every report this
                // client sends is a complete press, so no grab state is kept.
                break;
        }
    }

    private void handleAck(int ack) {
        synchronized (lock) {
            int ackDelta = (ack - outSeqAcked) & 0xffff;
            if (ackDelta == 0 || ackDelta > 0x8000) {
                return;
            }
            int advanceDelta = (ack - outSeqReliable) & 0xffff;
            if (advanceDelta != 0 && advanceDelta < 0x8000) {
                return;
            }
            outSeqAcked = ack;
            Iterator<Map.Entry<Integer, PendingPacket>> iterator =
                    pending.entrySet().iterator();
            while (iterator.hasNext()) {
                Map.Entry<Integer, PendingPacket> entry = iterator.next();
                int delta = (ack - entry.getKey()) & 0xffff;
                if (delta < 0x8000) {
                    iterator.remove();
                }
            }
        }
    }

    private void sendConnectRequestLocked() {
        sendReliableLocked(CMD_CONN_REQ, new byte[]{0, 0, 0, 0});
    }

    private void sendDeviceNewLocked() {
        sendReliableLocked(CMD_APP + FOILS_DEVICE_NEW, buildDeviceNew());
    }

    private void sendDeviceDroppedLocked() {
        if (socket == null) {
            return;
        }
        sendReliableLocked(CMD_APP + FOILS_DEVICE_DROPPED, new byte[8]);
    }

    private void sendPingLocked(long now) {
        byte[] payload = new byte[8];
        putLong(payload, 0, now);
        sendReliableLocked(CMD_PING, payload);
    }

    private void sendCommandLocked(int report, int code, int bits) {
        sendReliableLocked(CMD_APP + FOILS_DATA, commandPayload(report, code, bits));
        sendReliableLocked(CMD_APP + FOILS_DATA, commandPayload(report, 0, bits));
    }

    /**
     * Sends the release report for a key that is still held down. A new press
     * on the same report must not overlap the previous one, so flush it first.
     */
    private void flushKeyReleaseLocked(int report) {
        if (!keyReleasePending.remove(report)) {
            return;
        }
        Integer bits = keyReleaseBits.remove(report);
        bumpKeyReleaseTokenLocked(report);
        if (bits != null) {
            sendReliableLocked(CMD_APP + FOILS_DATA,
                    commandPayload(report, 0, bits));
        }
    }

    /**
     * Keeps the current key pressed for {@link #KEY_HOLD_MS} before releasing
     * it, matching the reference client's press duration.
     */
    private void holdKeyLocked(HidKey key) {
        int token = bumpKeyReleaseTokenLocked(key.report);
        keyReleaseBits.put(key.report, key.bits);
        keyReleasePending.add(key.report);
        try {
            scheduler.schedule(() -> releaseKey(key.report, key.bits, token),
                    KEY_HOLD_MS, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException ignored) {
            // The client is already closed; there is nothing to release.
        }
    }

    private void releaseKey(int report, int bits, int token) {
        synchronized (lock) {
            if (closed || !keyReleasePending.contains(report)
                    || !Integer.valueOf(token).equals(keyReleaseTokens.get(report))) {
                return;
            }
            keyReleasePending.remove(report);
            keyReleaseBits.remove(report);
            bumpKeyReleaseTokenLocked(report);
            sendReliableLocked(CMD_APP + FOILS_DATA,
                    commandPayload(report, 0, bits));
        }
    }

    private int bumpKeyReleaseTokenLocked(int report) {
        return keyReleaseTokens.merge(report, 1, Integer::sum);
    }

    private void sendReliableLocked(int command, byte[] payload) {
        if (closed || socket == null) {
            return;
        }
        outSeqReliable = (outSeqReliable + 1) & 0xffff;
        outSeqUnreliable = 0;
        int sequence = outSeqReliable;
        pending.put(sequence, new PendingPacket(command, payload));
        sendPacketLocked(command, OPT_RELIABLE, 0, sequence, 0, payload);
        scheduleRetransmit(sequence, INITIAL_RTO_MS);
    }

    private void sendUnreliableLocked(int command, boolean acknowledge, byte[] payload) {
        if (closed || socket == null) {
            return;
        }
        outSeqUnreliable = (outSeqUnreliable + 1) & 0xffff;
        sendPacketLocked(command, acknowledge ? OPT_ACK : 0,
                acknowledge ? inSeqReliable : 0,
                outSeqReliable, outSeqUnreliable, payload);
    }

    private void sendAcknowledgementLocked() {
        sendUnreliableLocked(CMD_NOOP, true, new byte[0]);
    }

    private void sendPacketLocked(int command, int options, int reliableAck,
                                  int reliable, int unreliable, byte[] payload) {
        DatagramSocket current = socket;
        if (closed || current == null) {
            return;
        }
        byte[] packet = new byte[8 + payload.length];
        packet[0] = (byte) command;
        packet[1] = (byte) options;
        putShort(packet, 2, reliableAck);
        putShort(packet, 4, reliable);
        putShort(packet, 6, unreliable);
        System.arraycopy(payload, 0, packet, 8, payload.length);
        try {
            current.send(new DatagramPacket(packet, packet.length));
            lastSentAt = System.currentTimeMillis();
        } catch (IOException ignored) {
            // The receive loop detects a dead connection.
        }
    }

    private void scheduleRetransmit(int sequence, long delayMs) {
        try {
            scheduler.schedule(() -> retransmit(sequence), delayMs, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException ignored) {
            // The client is already closed.
        }
    }

    private void retransmit(int sequence) {
        long nextDelay;
        synchronized (lock) {
            if (closed) {
                return;
            }
            PendingPacket packet = pending.get(sequence);
            if (packet == null) {
                return;
            }
            if (packet.attempts >= MAX_RETRANSMIT_ATTEMPTS) {
                pending.remove(sequence);
                return;
            }
            packet.attempts++;
            sendPacketLocked(packet.command, OPT_RELIABLE | OPT_RETRANSMITTED,
                    0, sequence, 0, packet.payload);
            packet.rto = Math.min(packet.rto * 2, MAX_RTO_MS);
            nextDelay = packet.rto;
        }
        scheduleRetransmit(sequence, nextDelay);
    }

    private static byte[] buildDeviceNew() {
        int descriptorSize = (REPORT_DESCRIPTOR.length + 3) & ~3;
        int physicalOffset = DEVICE_DESCRIPTOR_OFFSET + descriptorSize;
        int structOffset = 8;
        byte[] payload = new byte[structOffset + DEVICE_DESCRIPTOR_OFFSET
                + descriptorSize + 8];

        // Foils HID header: device id (0) and report id (0).
        putInt(payload, 0, 0);
        putInt(payload, 4, 0);

        byte[] name = "FreeRemote".getBytes(StandardCharsets.UTF_8);
        System.arraycopy(name, 0, payload, structOffset, Math.min(name.length,
                DEVICE_NAME_LENGTH - 1));

        int serialOffset = structOffset + DEVICE_NAME_LENGTH;
        int headerOffset = serialOffset + DEVICE_SERIAL_LENGTH;
        putShort(payload, headerOffset, 0);
        putShort(payload, headerOffset + 2, DEVICE_VERSION);
        putShort(payload, headerOffset + 4, DEVICE_DESCRIPTOR_OFFSET);
        putShort(payload, headerOffset + 6, REPORT_DESCRIPTOR.length);
        putShort(payload, headerOffset + 8, physicalOffset);
        putShort(payload, headerOffset + 10, 0);
        putShort(payload, headerOffset + 12, physicalOffset);
        putShort(payload, headerOffset + 14, 0);

        System.arraycopy(REPORT_DESCRIPTOR, 0, payload,
                structOffset + DEVICE_DESCRIPTOR_OFFSET, REPORT_DESCRIPTOR.length);
        return payload;
    }

    private static byte[] commandPayload(int report, int code, int bits) {
        byte[] payload = new byte[8 + bits / 8];
        putInt(payload, 0, 0);
        putInt(payload, 4, report);
        if (bits == 32) {
            putIntLe(payload, 8, code);
        } else if (bits == 16) {
            putShortLe(payload, 8, code);
        } else {
            payload[8] = (byte) code;
        }
        return payload;
    }

    private static void put(String name, int report, int code, int bits) {
        KEYS.put(name, new HidKey(report, code, bits));
    }

    private static int clampMouse(int value) {
        if (value > 127) {
            return 127;
        }
        if (value < -127) {
            return -127;
        }
        return value;
    }

    private static byte[] hex(String value) {
        byte[] result = new byte[value.length() / 2];
        for (int i = 0; i < result.length; i++) {
            result[i] = (byte) Integer.parseInt(
                    value.substring(i * 2, i * 2 + 2), 16);
        }
        return result;
    }

    private static int readShort(byte[] data, int offset) {
        return ((data[offset] & 0xff) << 8) | (data[offset + 1] & 0xff);
    }

    private static void putShort(byte[] data, int offset, int value) {
        data[offset] = (byte) (value >> 8);
        data[offset + 1] = (byte) value;
    }

    private static void putShortLe(byte[] data, int offset, int value) {
        data[offset] = (byte) value;
        data[offset + 1] = (byte) (value >> 8);
    }

    private static void putInt(byte[] data, int offset, int value) {
        data[offset] = (byte) (value >> 24);
        data[offset + 1] = (byte) (value >> 16);
        data[offset + 2] = (byte) (value >> 8);
        data[offset + 3] = (byte) value;
    }

    private static void putIntLe(byte[] data, int offset, int value) {
        data[offset] = (byte) value;
        data[offset + 1] = (byte) (value >> 8);
        data[offset + 2] = (byte) (value >> 16);
        data[offset + 3] = (byte) (value >> 24);
    }

    private static void putLong(byte[] data, int offset, long value) {
        data[offset] = (byte) (value >> 56);
        data[offset + 1] = (byte) (value >> 48);
        data[offset + 2] = (byte) (value >> 40);
        data[offset + 3] = (byte) (value >> 32);
        data[offset + 4] = (byte) (value >> 24);
        data[offset + 5] = (byte) (value >> 16);
        data[offset + 6] = (byte) (value >> 8);
        data[offset + 7] = (byte) value;
    }

    private static final class HidKey {
        final int report;
        final int code;
        final int bits;

        HidKey(int report, int code, int bits) {
            this.report = report;
            this.code = code;
            this.bits = bits;
        }
    }

    private static final class PendingPacket {
        final int command;
        final byte[] payload;
        int attempts;
        long rto = INITIAL_RTO_MS;

        PendingPacket(int command, byte[] payload) {
            this.command = command;
            this.payload = payload;
        }
    }
}
