package fr.tangoman.freeremote;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Small encrypted-preference store backed by an AndroidKeyStore AES key.
 * Values that cannot be encrypted are never written in clear text. The plain
 * prefix is still read for compatibility with values stored by older builds,
 * but new writes fail closed.
 */
final class SecurePrefs {

    private static final String PREFS = "secure_prefs";
    private static final String KEY_ALIAS = "freeremote-secure";
    private static final String PLAIN_PREFIX = "plain:";
    private static final String CIPHER_PREFIX = "gcm:";
    private static final int IV_LENGTH = 12;
    private static final int GCM_TAG_BITS = 128;

    private final SharedPreferences preferences;

    SecurePrefs(Context context) {
        preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    String getString(String key, String fallback) {
        String stored = preferences.getString(key, null);
        if (stored == null) {
            return fallback;
        }
        if (stored.startsWith(PLAIN_PREFIX)) {
            return stored.substring(PLAIN_PREFIX.length());
        }
        if (!stored.startsWith(CIPHER_PREFIX)) {
            return stored;
        }
        try {
            byte[] combined = Base64.decode(stored.substring(CIPHER_PREFIX.length()), Base64.NO_WRAP);
            if (combined.length < IV_LENGTH + 1) {
                return fallback;
            }
            byte[] iv = Arrays.copyOfRange(combined, 0, IV_LENGTH);
            byte[] cipherText = Arrays.copyOfRange(combined, IV_LENGTH, combined.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(GCM_TAG_BITS, iv));
            return new String(cipher.doFinal(cipherText), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            return fallback;
        }
    }

    /**
     * Stores a value encrypted with the AndroidKeyStore key.
     *
     * @return {@code true} when the value was stored, {@code false} when
     *         encryption failed. A failed write leaves any previous encrypted
     *         value untouched rather than falling back to clear text.
     */
    boolean putString(String key, String value) {
        return putString(key, value, false);
    }

    /**
     * Stores a value and waits for the write to reach disk. Used for the
     * client-identity password, which must be durable before the keystore file
     * it protects is written.
     */
    boolean putStringSync(String key, String value) {
        return putString(key, value, true);
    }

    private boolean putString(String key, String value, boolean synchronous) {
        if (value == null) {
            if (synchronous) {
                return preferences.edit().remove(key).commit();
            }
            preferences.edit().remove(key).apply();
            return true;
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            // AndroidKeyStore keys reject caller-provided IVs when encrypting
            // (IND-CPA is required by default), so the provider must generate
            // the IV. It is stored in front of the ciphertext for decryption.
            cipher.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = cipher.getIV();
            if (iv == null || iv.length != IV_LENGTH) {
                return false;
            }
            byte[] cipherText = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[iv.length + cipherText.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(cipherText, 0, combined, iv.length, cipherText.length);
            String encoded = Base64.encodeToString(combined, Base64.NO_WRAP);
            if (synchronous) {
                return preferences.edit().putString(key, CIPHER_PREFIX + encoded).commit();
            }
            preferences.edit().putString(key, CIPHER_PREFIX + encoded).apply();
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    void remove(String key) {
        preferences.edit().remove(key).apply();
    }

    boolean contains(String key) {
        return preferences.contains(key);
    }

    private SecretKey key() throws Exception {
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        if (keyStore.containsAlias(KEY_ALIAS)) {
            return (SecretKey) keyStore.getKey(KEY_ALIAS, null);
        }
        KeyGenerator generator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return generator.generateKey();
    }
}
