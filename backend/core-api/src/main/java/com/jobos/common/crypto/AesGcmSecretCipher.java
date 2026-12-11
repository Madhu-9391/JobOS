package com.jobos.common.crypto;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Objects;

/**
 * AES-256-GCM using only the JDK (no new dependency). Layout of a stored blob:
 * {@code nonce(12) || ciphertext || tag(16)}. A fresh random nonce is generated per encryption,
 * so encrypting the same secret twice yields different blobs.
 *
 * The master key comes from {@code jobos.security.encryption-key} (env JOBOS_ENCRYPTION_KEY) and
 * the app refuses to start without a real one - same fail-fast stance as the JWT secret.
 * Error messages never include the key or any plaintext.
 */
@Component
public class AesGcmSecretCipher implements SecretCipher {

    static final String PLACEHOLDER_KEY = "change_this_to_a_base64_encoded_32_byte_key";

    private static final int KEY_VERSION = 1;
    private static final int KEY_BYTES = 32;          // AES-256
    private static final int NONCE_BYTES = 12;        // the size GCM is designed around
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKey key;

    public AesGcmSecretCipher(@Value("${jobos.security.encryption-key}") String base64Key) {
        if (base64Key == null || base64Key.isBlank() || PLACEHOLDER_KEY.equals(base64Key.trim())) {
            throw new IllegalStateException(
                    "jobos.security.encryption-key is not set (or is still the placeholder). "
                            + "Set JOBOS_ENCRYPTION_KEY in your .env - `make up` generates one for you. "
                            + "This key encrypts users' stored AI provider keys: back it up separately "
                            + "from the database, because without it those keys cannot be recovered.");
        }
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(base64Key.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(
                    "jobos.security.encryption-key must be valid base64 of 32 random bytes.");
        }
        if (raw.length != KEY_BYTES) {
            throw new IllegalStateException(
                    "jobos.security.encryption-key must decode to exactly " + KEY_BYTES
                            + " bytes (AES-256); got " + raw.length + ".");
        }
        this.key = new SecretKeySpec(raw, "AES");
    }

    @Override
    public byte[] encrypt(String plaintext, String aad) {
        if (plaintext == null || plaintext.isBlank()) {
            throw new IllegalArgumentException("Nothing to encrypt");
        }
        Objects.requireNonNull(aad, "aad");
        try {
            byte[] nonce = new byte[NONCE_BYTES];
            RANDOM.nextBytes(nonce);

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));

            byte[] blob = new byte[NONCE_BYTES + encrypted.length];
            System.arraycopy(nonce, 0, blob, 0, NONCE_BYTES);
            System.arraycopy(encrypted, 0, blob, NONCE_BYTES, encrypted.length);
            return blob;
        } catch (GeneralSecurityException e) {
            throw new SecretCipherException("Encryption failed", e);
        }
    }

    @Override
    public String decrypt(byte[] blob, int keyVersion, String aad) {
        if (keyVersion != KEY_VERSION) {
            throw new SecretCipherException("Unsupported key version " + keyVersion);
        }
        if (blob == null || blob.length < NONCE_BYTES + TAG_BITS / 8) {
            throw new SecretCipherException("Stored secret is malformed");
        }
        Objects.requireNonNull(aad, "aad");
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, blob, 0, NONCE_BYTES));
            cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
            byte[] plain = cipher.doFinal(blob, NONCE_BYTES, blob.length - NONCE_BYTES);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            // A bad tag means wrong key, wrong aad, or tampered data - intentionally indistinguishable.
            throw new SecretCipherException("Unable to decrypt stored secret", e);
        }
    }

    @Override
    public int currentKeyVersion() {
        return KEY_VERSION;
    }
}
