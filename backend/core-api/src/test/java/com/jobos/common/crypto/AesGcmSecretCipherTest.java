package com.jobos.common.crypto;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class AesGcmSecretCipherTest {

    private static final String AAD = "user-1|OPENAI";
    private static final String SECRET = "sk-test-1234567890abcdef";

    private static String randomKey(int bytes) {
        byte[] b = new byte[bytes];
        new SecureRandom().nextBytes(b);
        return Base64.getEncoder().encodeToString(b);
    }

    private final AesGcmSecretCipher cipher = new AesGcmSecretCipher(randomKey(32));

    @Test
    void roundTripsASecret() {
        byte[] blob = cipher.encrypt(SECRET, AAD);
        assertEquals(SECRET, cipher.decrypt(blob, cipher.currentKeyVersion(), AAD));
    }

    @Test
    void roundTripsNonAsciiSecrets() {
        String unicode = "k\u00e9y-\u2603-\u65e5\u672c";
        assertEquals(unicode, cipher.decrypt(cipher.encrypt(unicode, AAD), 1, AAD));
    }

    @Test
    void encryptingTheSameSecretTwiceGivesDifferentBlobs() {
        byte[] first = cipher.encrypt(SECRET, AAD);
        byte[] second = cipher.encrypt(SECRET, AAD);
        assertFalse(Arrays.equals(first, second), "a reused nonce would be a serious GCM weakness");
    }

    @Test
    void blobDoesNotContainThePlaintext() {
        byte[] blob = cipher.encrypt(SECRET, AAD);
        assertFalse(new String(blob, StandardCharsets.ISO_8859_1).contains(SECRET));
    }

    @Test
    void blobHasNoncePlusCiphertextPlusTagLength() {
        byte[] blob = cipher.encrypt(SECRET, AAD);
        assertEquals(12 + SECRET.getBytes(StandardCharsets.UTF_8).length + 16, blob.length);
    }

    @Test
    void tamperedCiphertextIsRejected() {
        byte[] blob = cipher.encrypt(SECRET, AAD);
        blob[blob.length - 1] ^= 0x01;   // flips a bit inside the auth tag
        assertThrows(SecretCipher.SecretCipherException.class, () -> cipher.decrypt(blob, 1, AAD));
    }

    @Test
    void tamperedNonceIsRejected() {
        byte[] blob = cipher.encrypt(SECRET, AAD);
        blob[0] ^= 0x01;
        assertThrows(SecretCipher.SecretCipherException.class, () -> cipher.decrypt(blob, 1, AAD));
    }

    @Test
    void aBlobMovedToAnotherUserOrProviderIsRejected() {
        byte[] blob = cipher.encrypt(SECRET, "user-1|OPENAI");
        assertThrows(SecretCipher.SecretCipherException.class, () -> cipher.decrypt(blob, 1, "user-2|OPENAI"));
        assertThrows(SecretCipher.SecretCipherException.class, () -> cipher.decrypt(blob, 1, "user-1|GROQ"));
    }

    @Test
    void aDifferentMasterKeyCannotDecrypt() {
        byte[] blob = cipher.encrypt(SECRET, AAD);
        AesGcmSecretCipher other = new AesGcmSecretCipher(randomKey(32));
        assertThrows(SecretCipher.SecretCipherException.class, () -> other.decrypt(blob, 1, AAD));
    }

    @Test
    void truncatedOrMissingBlobsAreRejected() {
        assertThrows(SecretCipher.SecretCipherException.class, () -> cipher.decrypt(new byte[10], 1, AAD));
        assertThrows(SecretCipher.SecretCipherException.class, () -> cipher.decrypt(null, 1, AAD));
    }

    @Test
    void unsupportedKeyVersionIsRejected() {
        byte[] blob = cipher.encrypt(SECRET, AAD);
        assertThrows(SecretCipher.SecretCipherException.class, () -> cipher.decrypt(blob, 99, AAD));
    }

    @Test
    void refusesToEncryptNothing() {
        assertThrows(IllegalArgumentException.class, () -> cipher.encrypt("", AAD));
        assertThrows(IllegalArgumentException.class, () -> cipher.encrypt("   ", AAD));
        assertThrows(IllegalArgumentException.class, () -> cipher.encrypt(null, AAD));
    }

    @Test
    void constructorRejectsMissingOrPlaceholderKeys() {
        assertThrows(IllegalStateException.class, () -> new AesGcmSecretCipher(null));
        assertThrows(IllegalStateException.class, () -> new AesGcmSecretCipher(""));
        assertThrows(IllegalStateException.class, () -> new AesGcmSecretCipher("   "));
        assertThrows(IllegalStateException.class, () -> new AesGcmSecretCipher(AesGcmSecretCipher.PLACEHOLDER_KEY));
    }

    @Test
    void constructorRejectsMalformedKeys() {
        assertThrows(IllegalStateException.class, () -> new AesGcmSecretCipher("not base64 !!"));

        String sixteenBytes = randomKey(16);
        IllegalStateException wrongLength = assertThrows(IllegalStateException.class,
                () -> new AesGcmSecretCipher(sixteenBytes));
        assertFalse(wrongLength.getMessage().contains(sixteenBytes), "errors must never echo the key");
    }

    @Test
    void failureMessagesNeverContainSecretMaterial() {
        byte[] blob = cipher.encrypt(SECRET, AAD);
        SecretCipher.SecretCipherException ex = assertThrows(SecretCipher.SecretCipherException.class,
                () -> cipher.decrypt(blob, 1, "someone-else"));
        assertFalse(ex.getMessage().contains(SECRET));
    }
}
