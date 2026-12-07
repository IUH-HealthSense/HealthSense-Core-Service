package fit.iuh.se.hschat.service.message;

import fit.iuh.se.hsshared.advice.entity.AppException;
import fit.iuh.se.hsshared.advice.entity.enums.ErrorCode;
import java.util.Locale;
import java.util.Map;

public final class ChatAttachmentPolicy {
    private ChatAttachmentPolicy() {}
    private static final Map<String, String> TYPES = Map.ofEntries(
            Map.entry("jpg", "image/jpeg"), Map.entry("jpeg", "image/jpeg"),
            Map.entry("png", "image/png"), Map.entry("webp", "image/webp"),
            Map.entry("pdf", "application/pdf"), Map.entry("txt", "text/plain"), Map.entry("csv", "text/csv"),
            Map.entry("doc", "application/msword"),
            Map.entry("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            Map.entry("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            Map.entry("zip", "application/zip"));

    public static String contentType(String name, byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > ChatAttachmentStorage.MAX_BYTES)
            throw AppException.of(ErrorCode.INVALID_PARAMETER, "detail.chat-file-size");
        String extension = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        String type = TYPES.get(extension);
        boolean valid = type != null && switch (extension) {
            case "jpg", "jpeg" -> starts(bytes, 0xff, 0xd8, 0xff);
            case "png" -> starts(bytes, 0x89, 0x50, 0x4e, 0x47, 13, 10, 26, 10);
            case "webp" -> textAt(bytes, 0, "RIFF") && textAt(bytes, 8, "WEBP");
            case "pdf" -> textAt(bytes, 0, "%PDF-");
            case "doc" -> starts(bytes, 0xd0, 0xcf, 0x11, 0xe0, 0xa1, 0xb1, 0x1a, 0xe1);
            case "zip", "docx", "xlsx" -> starts(bytes, 0x50, 0x4b, 3, 4) || starts(bytes, 0x50, 0x4b, 5, 6);
            case "txt", "csv" -> !containsZero(bytes);
            default -> false;
        };
        if (!valid) throw AppException.of(ErrorCode.INVALID_PARAMETER, "detail.chat-file-type");
        return type;
    }

    public static String safeName(String original) {
        String name = original == null ? "file" : original.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}]", "_").strip();
        if (name.isBlank() || name.length() > 255) throw AppException.of(ErrorCode.INVALID_PARAMETER, "detail.chat-file-name");
        return name;
    }

    private static boolean starts(byte[] bytes, int... prefix) {
        if (bytes.length < prefix.length) return false;
        for (int i = 0; i < prefix.length; i++) if ((bytes[i] & 0xff) != prefix[i]) return false;
        return true;
    }
    private static boolean textAt(byte[] bytes, int offset, String text) {
        if (bytes.length < offset + text.length()) return false;
        for (int i = 0; i < text.length(); i++) if (bytes[offset + i] != text.charAt(i)) return false;
        return true;
    }
    private static boolean containsZero(byte[] bytes) {
        for (byte value : bytes) if (value == 0) return true;
        return false;
    }
}
