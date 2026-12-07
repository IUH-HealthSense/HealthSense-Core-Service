package fit.iuh.se.hschat.entity.enums;

public enum ConsultationCallStatus {
    RINGING, CONNECTING, ACTIVE, REJECTED, MISSED, CANCELLED, ENDED, FAILED;

    public boolean isLive() { return this == RINGING || this == CONNECTING || this == ACTIVE; }
}
