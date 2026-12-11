package com.jobos.common.crypto;

/**
 * Encrypts small secrets (users' AI provider API keys) for storage. An interface so the
 * master-key source can later move to a KMS/Vault without touching callers.
 *
 * Every secret is bound to an "aad" string (authenticated associated data) - callers pass the
 * owner and purpose, e.g. "<userId>|OPENAI". Decryption only succeeds with the same aad, so a
 * ciphertext copied to another user's row (or another provider's) is rejected.
 */
public interface SecretCipher {

    /** @return an opaque blob (nonce + ciphertext + auth tag) safe to store in a bytea column */
    byte[] encrypt(String plaintext, String aad);

    /**
     * @param keyVersion the version returned by currentKeyVersion() when the blob was written
     * @throws SecretCipherException if the key, aad, or data is wrong or has been tampered with
     *         (deliberately not distinguishable - and the message never contains secret material)
     */
    String decrypt(byte[] blob, int keyVersion, String aad);

    int currentKeyVersion();

    class SecretCipherException extends RuntimeException {
        public SecretCipherException(String message) {
            super(message);
        }

        public SecretCipherException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
