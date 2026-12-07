-- Either student may end an accepted peer mentoring (CANCELLED); who did it, when and their optional reason stay on
-- the request. Additive: older code never writes CANCELLED.
-- Either student may also cancel one session and book another on the same mentoring, so a request's meetings are
-- unique only among those not cancelled.
ALTER TABLE mentorship_request DROP CONSTRAINT chk_mentorship_request_status;
ALTER TABLE mentorship_request ADD CONSTRAINT chk_mentorship_request_status
    CHECK (status IN (
        'PENDING',
        'MORE_INFO_REQUESTED',
        'COUNTER_PROPOSED',
        'ACCEPTED',
        'DECLINED',
        'WITHDRAWN',
        'CANCELLED'
    ));

ALTER TABLE mentorship_request
    ADD COLUMN cancelled_at TIMESTAMPTZ,
    ADD COLUMN cancelled_by_id UUID REFERENCES app_user (id) ON DELETE SET NULL,
    ADD COLUMN cancel_reason VARCHAR(500);

CREATE INDEX idx_mentorship_request_cancelled_by ON mentorship_request (cancelled_by_id)
    WHERE cancelled_by_id IS NOT NULL;

DROP INDEX uq_meeting_mentorship_request;
CREATE UNIQUE INDEX uq_meeting_mentorship_request
    ON meeting (mentorship_request_id)
    WHERE mentorship_request_id IS NOT NULL AND status <> 'CANCELLED';
