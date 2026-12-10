-- Who cancelled a meeting, when and why stay on the meeting; nothing is deleted. A cancel less than 24 hours before
-- the start is a late cancel. Additive: older code leaves every column empty.
ALTER TABLE meeting
    ADD COLUMN cancelled_at TIMESTAMPTZ,
    ADD COLUMN cancelled_by_id UUID REFERENCES app_user (id) ON DELETE SET NULL,
    ADD COLUMN cancel_category VARCHAR(32),
    ADD COLUMN cancel_note VARCHAR(500),
    ADD COLUMN cancelled_late BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE meeting ADD CONSTRAINT chk_meeting_cancel_category
    CHECK (cancel_category IS NULL OR cancel_category IN (
        'EXAM_OR_CLASS',
        'PERSONAL',
        'MENTOR_UNAVAILABLE',
        'OTHER',
        'MENTORING_ENDED'
    ));

CREATE INDEX idx_meeting_cancelled_by ON meeting (cancelled_by_id)
    WHERE cancelled_by_id IS NOT NULL;
