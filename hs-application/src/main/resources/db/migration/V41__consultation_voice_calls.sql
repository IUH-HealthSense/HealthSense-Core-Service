CREATE TABLE consultation_calls (
    id UUID PRIMARY KEY,
    session_id BIGINT NOT NULL REFERENCES consultation_sessions(id),
    caller_id BIGINT NOT NULL REFERENCES user_accounts(id),
    callee_id BIGINT NOT NULL REFERENCES user_accounts(id),
    request_id UUID NOT NULL,
    status VARCHAR(20) NOT NULL CHECK (status IN ('RINGING','CONNECTING','ACTIVE','REJECTED','MISSED','CANCELLED','ENDED','FAILED')),
    created_at TIMESTAMPTZ NOT NULL,
    ringing_expires_at TIMESTAMPTZ NOT NULL,
    accepted_at TIMESTAMPTZ,
    started_at TIMESTAMPTZ,
    ended_at TIMESTAMPTZ,
    end_reason VARCHAR(40),
    caller_joined_at TIMESTAMPTZ,
    callee_joined_at TIMESTAMPTZ,
    caller_seen_at TIMESTAMPTZ,
    callee_seen_at TIMESTAMPTZ,
    caller_client_id UUID,
    callee_client_id UUID,
    room_closed BOOLEAN NOT NULL DEFAULT FALSE,
    message_projected BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT uq_call_request UNIQUE (caller_id, request_id),
    CONSTRAINT ck_call_different_users CHECK (caller_id <> callee_id)
);
CREATE UNIQUE INDEX uq_live_call_per_session ON consultation_calls(session_id)
    WHERE status IN ('RINGING','CONNECTING','ACTIVE');
CREATE INDEX idx_call_caller_status ON consultation_calls(caller_id, status);
CREATE INDEX idx_call_callee_status ON consultation_calls(callee_id, status);
CREATE INDEX idx_call_maintenance ON consultation_calls(created_at)
    WHERE status IN ('RINGING','CONNECTING','ACTIVE') OR NOT room_closed OR NOT message_projected;
