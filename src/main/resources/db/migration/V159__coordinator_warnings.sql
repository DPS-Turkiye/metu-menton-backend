-- The coordinator home's warnings (21 Dec): each program sets when a student counts as inactive, how far under their
-- weekly team target an İŞKUR intern may log, and how long a team message may wait for a reply.
ALTER TABLE program ADD COLUMN inactive_after_days INTEGER NOT NULL DEFAULT 14;
ALTER TABLE program ADD COLUMN iskur_hours_min_percent INTEGER NOT NULL DEFAULT 80;
ALTER TABLE program ADD COLUMN unanswered_message_days INTEGER NOT NULL DEFAULT 3;
ALTER TABLE program ADD CONSTRAINT chk_program_inactive_after_days CHECK (inactive_after_days BETWEEN 1 AND 90);
ALTER TABLE program ADD CONSTRAINT chk_program_iskur_hours_min_percent CHECK (iskur_hours_min_percent BETWEEN 1 AND 100);
ALTER TABLE program ADD CONSTRAINT chk_program_unanswered_message_days CHECK (unanswered_message_days BETWEEN 1 AND 30);

-- What "inactive" counts from: when the browser last started a session, and when a pending account was approved. Both
-- unknown for what happened before this migration.
ALTER TABLE app_user ADD COLUMN last_seen_at TIMESTAMPTZ;
ALTER TABLE app_user ADD COLUMN approved_at TIMESTAMPTZ;

-- A warning a coordinator marked as handled: hidden from every coordinator of the program for seven days, unless its
-- severity rises above the one stored here. One row per warning; handling it again moves the row.
CREATE TABLE coordinator_warning_handled (
    id          UUID PRIMARY KEY,
    program_id  UUID         NOT NULL REFERENCES program(id) ON DELETE CASCADE,
    kind        VARCHAR(24)  NOT NULL,
    subject_key VARCHAR(120) NOT NULL,
    severity    INTEGER      NOT NULL,
    handled_by  UUID         REFERENCES app_user(id) ON DELETE SET NULL,
    handled_at  TIMESTAMPTZ  NOT NULL,
    CONSTRAINT uq_coordinator_warning_handled UNIQUE (program_id, kind, subject_key),
    CONSTRAINT chk_coordinator_warning_handled_kind
        CHECK (kind IN ('INACTIVE_STUDENT', 'NO_SHOW', 'ISKUR_HOURS_BEHIND', 'UNANSWERED_MESSAGE'))
);
-- For the handled_by foreign key (ON DELETE SET NULL).
CREATE INDEX idx_coordinator_warning_handled_by ON coordinator_warning_handled (handled_by);
