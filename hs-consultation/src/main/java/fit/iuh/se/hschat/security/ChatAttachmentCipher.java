package fit.iuh.se.hschat.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/** Binary envelope: version (1 byte), random nonce (12 bytes), ciphertext and GCM tag. */
@Component
public class ChatAttachmentCipher {
    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public ChatAttachmentCipher(@Value("${app.chat.attachments.encryption-key}") String encodedKey) {
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(encodedKey);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("CHAT_ATTACHMENT_ENCRYPTION_KEY must encode 32 random bytes in Base64");
        }
        if (decoded.length != 32) throw new IllegalArgumentException("CHAT_ATTACHMENT_ENCRYPTION_KEY must encode exactly 32 bytes");
        key = new SecretKeySpec(decoded, "AES");
        Arrays.fill(decoded, (byte) 0);
    }

    public byte[] encrypt(byte[] plaintext, String context) {
        byte[] nonce = new byte[12];
        random.nextBytes(nonce);
        try {
            byte[] encrypted = cipher(Cipher.ENCRYPT_MODE, nonce, context).doFinal(plaintext);
            return ByteBuffer.allocate(13 + encrypted.length).put((byte) 1).put(nonce).put(encrypted).array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Unable to encrypt consultation attachment", e);
        }
    }

    public byte[] decrypt(byte[] envelope, String context) {
        if (envelope.length < 29 || envelope[0] != 1) throw new IllegalStateException("Invalid attachment encryption envelope");
        try {
            return cipher(Cipher.DECRYPT_MODE, Arrays.copyOfRange(envelope, 1, 13), context)
                    .doFinal(envelope, 13, envelope.length - 13);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Unable to authenticate consultation attachment", e);
        }
    }

    private Cipher cipher(int mode, byte[] nonce, String context) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(128, nonce));
        cipher.updateAAD(context.getBytes(StandardCharsets.UTF_8));
        return cipher;
    }
}
