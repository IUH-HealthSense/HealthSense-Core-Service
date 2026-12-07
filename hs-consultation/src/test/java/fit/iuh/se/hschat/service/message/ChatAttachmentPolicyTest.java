package fit.iuh.se.hschat.service.message;

import fit.iuh.se.hsshared.advice.entity.AppException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ChatAttachmentPolicyTest {
    @Test
    void derivesMimeFromAllowedExtensionAndChecksSignature() {
        assertEquals("application/pdf", ChatAttachmentPolicy.contentType("result.PDF", "%PDF-1.7".getBytes()));
        assertThrows(AppException.class, () -> ChatAttachmentPolicy.contentType("animation.gif", "GIF89a".getBytes()));
        byte[] officeHeader = {(byte) 0xd0, (byte) 0xcf, 0x11, (byte) 0xe0, (byte) 0xa1, (byte) 0xb1, 0x1a, (byte) 0xe1};
        assertThrows(AppException.class, () -> ChatAttachmentPolicy.contentType("legacy.xls", officeHeader));
        assertEquals("application/msword", ChatAttachmentPolicy.contentType("document.doc", officeHeader));
        assertEquals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                ChatAttachmentPolicy.contentType("sheet.xlsx", new byte[]{0x50, 0x4b, 3, 4}));
        assertEquals("text/plain", ChatAttachmentPolicy.contentType("note.txt", "Kết quả khám".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertThrows(AppException.class, () -> ChatAttachmentPolicy.contentType("fake.png", "<html>bad</html>".getBytes()));
        assertThrows(AppException.class, () -> ChatAttachmentPolicy.contentType("bad.svg", "<svg/>".getBytes()));
        assertThrows(AppException.class, () -> ChatAttachmentPolicy.contentType("bad.exe", new byte[]{1, 2}));
        assertThrows(AppException.class, () -> ChatAttachmentPolicy.contentType("empty.pdf", new byte[0]));
        assertThrows(AppException.class, () -> ChatAttachmentPolicy.contentType("large.txt", new byte[ChatAttachmentStorage.MAX_BYTES + 1]));
        assertEquals("result.pdf", ChatAttachmentPolicy.safeName("C:\\private\\result.pdf"));
        assertEquals("a_b.pdf", ChatAttachmentPolicy.safeName("a\nb.pdf"));
    }
}
