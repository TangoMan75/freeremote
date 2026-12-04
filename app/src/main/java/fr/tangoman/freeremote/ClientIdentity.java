package fr.tangoman.freeremote;

import android.content.Context;
import android.util.Base64;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;

import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;

/**
 * Holds the per-install client identity used for Android TV pairing.
 *
 * <p>The key pair is generated on-device and stored in an app-private PKCS#12
 * file. The file password is generated randomly and kept in {@link SecurePrefs}.</p>
 */
final class ClientIdentity {

    private static final String ALIAS = "freeremote-client";
    private static final String FILE_NAME = "client.p12";
    private static final String PASSWORD_KEY = "client_p12_password";

    private ClientIdentity() {
    }

    static KeyManager[] keyManagers(Context context) throws Exception {
        KeyStore keyStore = loadOrCreate(context);
        KeyManagerFactory factory = KeyManagerFactory.getInstance(
                KeyManagerFactory.getDefaultAlgorithm());
        factory.init(keyStore, password(context));
        return factory.getKeyManagers();
    }

    static X509Certificate certificate(Context context) throws Exception {
        KeyStore keyStore = loadOrCreate(context);
        Certificate certificate = keyStore.getCertificate(ALIAS);
        if (certificate instanceof X509Certificate) {
            return (X509Certificate) certificate;
        }
        throw new IllegalStateException("Client certificate missing");
    }

    private static KeyStore loadOrCreate(Context context) throws Exception {
        File file = new File(context.getFilesDir(), FILE_NAME);
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        char[] password = password(context);

        if (file.isFile()) {
            try (FileInputStream in = new FileInputStream(file)) {
                keyStore.load(in, password);
            }
            if (!keyStore.containsAlias(ALIAS)
                    || keyStore.getCertificate(ALIAS) == null) {
                throw new IllegalStateException(
                        "The stored Android TV client identity is incomplete; re-pair the TV");
            }
            return keyStore;
        }

        keyStore.load(null, password);
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair keyPair = generator.generateKeyPair();
        X509Certificate certificate = Der.selfSignedCertificate(
                keyPair.getPrivate(), keyPair.getPublic(), "FreeRemote");
        keyStore.setKeyEntry(ALIAS, keyPair.getPrivate(), password,
                new Certificate[]{certificate});

        try (FileOutputStream out = new FileOutputStream(file)) {
            keyStore.store(out, password);
        }
        return keyStore;
    }

    private static char[] password(Context context) {
        SecurePrefs prefs = new SecurePrefs(context);
        String stored = prefs.getString(PASSWORD_KEY, null);
        if (stored != null && !stored.isEmpty()) {
            return stored.toCharArray();
        }
        // Never mint a new password while an identity file exists: that would
        // make the file unreadable and silently rotate the pairing identity.
        File file = new File(context.getFilesDir(), FILE_NAME);
        if (file.isFile()) {
            throw new IllegalStateException(
                    "The Android TV client identity password is missing; re-pair the TV");
        }
        byte[] random = new byte[24];
        new SecureRandom().nextBytes(random);
        String generated = Base64.encodeToString(random, Base64.NO_WRAP);
        if (!prefs.putStringSync(PASSWORD_KEY, generated)) {
            throw new IllegalStateException(
                    "Could not store the client identity password securely");
        }
        return generated.toCharArray();
    }

    static PrivateKey privateKey(Context context) throws Exception {
        KeyStore keyStore = loadOrCreate(context);
        return (PrivateKey) keyStore.getKey(ALIAS, password(context));
    }
}
