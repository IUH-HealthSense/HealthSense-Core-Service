package fit.iuh.se.hshealthrecord.entity.enums;

/**
 * Phân loại nguyên nhân thất bại khi phân tích AI để client quyết định
 * giữ bản đo tạm để thử lại (lỗi hạ tầng) hay yêu cầu người dùng đo lại (lỗi tín hiệu/dữ liệu).
 */
public enum RecordFailureCode {
    POOR_SIGNAL,
    INVALID_DATA,
    SYSTEM_ERROR
}
