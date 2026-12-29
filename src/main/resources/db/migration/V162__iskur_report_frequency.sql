-- How a program's İŞKUR team members send their work log (28 Dec): the week, each day, or both. One row per change,
-- in force from its Monday until the next row; a program without rows sends weeks, as every program did before this.
-- Keeping the past rows lets an old week follow the option it was worked under.
CREATE TABLE iskur_report_frequency (
    id              UUID PRIMARY KEY,
    program_id      UUID NOT NULL REFERENCES program (id) ON DELETE CASCADE,
    effective_from  DATE NOT NULL,
    frequency       VARCHAR(16) NOT NULL,
    chosen_by       UUID REFERENCES app_user (id) ON DELETE SET NULL,
    chosen_at       TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_iskur_report_frequency UNIQUE (program_id, effective_from),
    CONSTRAINT chk_iskur_report_frequency_monday CHECK (EXTRACT(ISODOW FROM effective_from) = 1),
    CONSTRAINT chk_iskur_report_frequency_kind CHECK (frequency IN ('WEEKLY', 'DAILY', 'BOTH'))
);

CREATE INDEX ix_iskur_report_frequency_chosen_by ON iskur_report_frequency (chosen_by);

-- One sent day of a week's log; a day without a row was not sent. In a "daily" program the leader decides on it, with
-- the same rules as a week (V127); in "both" it is only sent, and the week is decided. The lines stay in
-- iskur_work_entry.
CREATE TABLE iskur_work_day (
    id                         UUID PRIMARY KEY,
    week_id                    UUID NOT NULL REFERENCES iskur_work_week (id) ON DELETE CASCADE,
    work_date                  DATE NOT NULL,
    status                     VARCHAR(24) NOT NULL,
    submitted_at               TIMESTAMPTZ NOT NULL,
    decision                   VARCHAR(16),
    decision_reason            VARCHAR(500),
    check_time_matches_work    BOOLEAN,
    check_effort_documented    BOOLEAN,
    check_outputs_sufficient   BOOLEAN,
    decided_by                 UUID REFERENCES app_user (id) ON DELETE SET NULL,
    decided_at                 TIMESTAMPTZ,
    objection                  VARCHAR(500),
    objected_at                TIMESTAMPTZ,
    created_at                 TIMESTAMPTZ NOT NULL,
    updated_at                 TIMESTAMPTZ NOT NULL,
    version                    BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_iskur_work_day UNIQUE (week_id, work_date),
    CONSTRAINT chk_iskur_work_day_status CHECK (status IN
        ('SUBMITTED', 'APPROVED', 'REVISION_REQUESTED', 'REJECTED')),
    CONSTRAINT chk_iskur_work_day_decision CHECK (decision IS NULL OR decision IN ('APPROVE', 'REVISION', 'REJECT')),
    CONSTRAINT chk_iskur_work_day_decided CHECK ((decision IS NULL) = (decided_at IS NULL)),
    CONSTRAINT chk_iskur_work_day_approved CHECK ((status = 'APPROVED') = (COALESCE(decision, '') = 'APPROVE')),
    CONSTRAINT chk_iskur_work_day_revision CHECK
        ((status = 'REVISION_REQUESTED') = (COALESCE(decision, '') = 'REVISION')),
    CONSTRAINT chk_iskur_work_day_rejected CHECK ((status = 'REJECTED') = (COALESCE(decision, '') = 'REJECT')),
    CONSTRAINT chk_iskur_work_day_reason CHECK (decision IS NULL OR decision = 'APPROVE'
        OR (decision_reason IS NOT NULL AND btrim(decision_reason) <> '')),
    CONSTRAINT chk_iskur_work_day_objection CHECK ((objection IS NULL) = (objected_at IS NULL)),
    CONSTRAINT chk_iskur_work_day_objection_on CHECK (objection IS NULL OR decision IN ('REVISION', 'REJECT'))
);

CREATE INDEX ix_iskur_work_day_decided_by ON iskur_work_day (decided_by);

-- A step about one day of the week; null for a step about the whole week.
ALTER TABLE iskur_week_event ADD COLUMN work_date DATE;
