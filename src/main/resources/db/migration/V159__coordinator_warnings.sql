-- The coordinator home's warnings (21 Dec): each program sets when a student counts as inactive, how far under their
-- weekly team target an İŞKUR intern may log, and how long a team message may wait for a reply.
ALTER TABLE program ADD COLUMN inactive_after_days INTEGER NOT NULL DEFAULT 14;
ALTER TABLE program ADD COLUMN iskur_hours_min_percent INTEGER NOT NULL DEFAULT 80;
ALTER TABLE program ADD COLUMN unanswered_message_days INTEGER NOT NULL DEFAULT 3;

-- A warning a coordinator marked as handled: hidden from every coordinator of the program for seven days, unless its
-- severity rises above the one stored here. One row per warning; handling it again moves the row.
CREATE TABLE coordinator_warning_handled (
    id          UUID PRIMARY KEY,
    program_id  UUID         NOT NULL REFERENCES program(id) ON DELETE CASCADE,
    kind        VARCHAR(24)  NOT NULL,
    subject_key VARCHAR(80)  NOT NULL,
    severity    INTEGER      NOT NULL,
    handled_by  UUID         REFERENCES app_user(id) ON DELETE SET NULL,
    handled_at  TIMESTAMPTZ  NOT NULL,
    CONSTRAINT uq_coordinator_warning_handled UNIQUE (program_id, kind, subject_key)
);
-- For the handled_by cascade when an account is erased.
CREATE INDEX idx_coordinator_warning_handled_by ON coordinator_warning_handled (handled_by);
