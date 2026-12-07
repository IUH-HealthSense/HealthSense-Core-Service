package fit.iuh.se.hschat.security;

import org.junit.jupiter.api.Test;
import java.util.Arrays;
import java.util.Base64;
import static org.junit.jupiter.api.Assertions.*;

class ChatAttachmentCipherTest {
    private final String key = Base64.getEncoder().encodeToString(new byte[32]);
    private final ChatAttachmentCipher cipher = new ChatAttachmentCipher(key);

    @Test
    void binaryRoundTripUsesFreshNonceAndAuthenticatesObjectKey() {
        byte[] bytes = new byte[1024];
        new java.security.SecureRandom().nextBytes(bytes);
        byte[] encrypted = cipher.encrypt(bytes, "sessions/1/messages/a/file.enc");
        assertEquals(bytes.length + 29, encrypted.length);
        assertFalse(Arrays.equals(encrypted, cipher.encrypt(bytes, "sessions/1/messages/a/file.enc")));
        assertArrayEquals(bytes, cipher.decrypt(encrypted, "sessions/1/messages/a/file.enc"));
        assertThrows(IllegalStateException.class, () -> cipher.decrypt(encrypted, "sessions/2/messages/a/file.enc"));
        encrypted[encrypted.length - 1] ^= 1;
        assertThrows(IllegalStateException.class, () -> cipher.decrypt(encrypted, "sessions/1/messages/a/file.enc"));
    }

    @Test
    void wrongKeyTruncationAndVersionFailClosed() {
        byte[] otherKey = new byte[32];
        otherKey[0] = 1;
        var other = new ChatAttachmentCipher(Base64.getEncoder().encodeToString(otherKey));
        byte[] encrypted = cipher.encrypt(new byte[]{0, 1, -1}, "key");
        assertThrows(IllegalStateException.class, () -> other.decrypt(encrypted, "key"));
        assertThrows(IllegalStateException.class, () -> cipher.decrypt(new byte[10], "key"));
        encrypted[0] = 2;
        assertThrows(IllegalStateException.class, () -> cipher.decrypt(encrypted, "key"));
    }

    @Test
    void configurationRejectsInvalidKeys() {
        assertThrows(IllegalArgumentException.class, () -> new ChatAttachmentCipher("bad!"));
        assertThrows(IllegalArgumentException.class, () -> new ChatAttachmentCipher("AAAA"));
    }
}
