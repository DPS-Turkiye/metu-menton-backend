-- The coordinator's tasks of the week for a unit or one team (Arya, 7 Dec 2026). They land with the team leaders, who
-- split them into person tasks with "Görev ata"; only those person tasks count toward anyone's team time, so the
-- estimate here is a guide. unit_id is set for a team task too: teams never move between units.
CREATE TABLE iskur_group_task (
    id                 UUID PRIMARY KEY,
    program_id         UUID NOT NULL REFERENCES program (id) ON DELETE CASCADE,
    scope              VARCHAR(8) NOT NULL,
    unit_id            UUID NOT NULL REFERENCES iskur_unit (id) ON DELETE CASCADE,
    team_id            UUID REFERENCES iskur_team (id) ON DELETE CASCADE,
    week_start         DATE NOT NULL,
    created_by         UUID REFERENCES app_user (id) ON DELETE SET NULL,
    title              VARCHAR(200) NOT NULL,
    kind               VARCHAR(24) NOT NULL,
    estimated_minutes  INTEGER,
    due_date           DATE,
    needs_output       BOOLEAN NOT NULL,
    description        VARCHAR(1000),
    created_at         TIMESTAMPTZ NOT NULL,
    updated_at         TIMESTAMPTZ NOT NULL,
    version            BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT chk_iskur_group_task_scope CHECK (scope IN ('UNIT', 'TEAM')),
    CONSTRAINT chk_iskur_group_task_target CHECK ((scope = 'TEAM') = (team_id IS NOT NULL)),
    CONSTRAINT chk_iskur_group_task_title CHECK (btrim(title) <> ''),
    CONSTRAINT chk_iskur_group_task_kind CHECK (kind IN ('TEAM_TASK', 'EVENT', 'CORPORATE', 'CONTRIBUTION_PROJECT')),
    CONSTRAINT chk_iskur_group_task_monday CHECK (EXTRACT(ISODOW FROM week_start) = 1),
    CONSTRAINT chk_iskur_group_task_due CHECK (due_date IS NULL
        OR (due_date >= week_start AND due_date <= week_start + 6)),
    CONSTRAINT chk_iskur_group_task_estimate CHECK (estimated_minutes IS NULL
        OR (estimated_minutes BETWEEN 60 AND 450 AND estimated_minutes % 30 = 0))
);

CREATE INDEX ix_iskur_group_task_program_week ON iskur_group_task (program_id, week_start);
CREATE INDEX ix_iskur_group_task_unit_week ON iskur_group_task (unit_id, week_start);
CREATE INDEX ix_iskur_group_task_team ON iskur_group_task (team_id);

-- A team leader's "Tamamlandı" for their own team; no row means the task is still open for that team.
CREATE TABLE iskur_group_task_completion (
    id                 UUID PRIMARY KEY,
    group_task_id      UUID NOT NULL REFERENCES iskur_group_task (id) ON DELETE CASCADE,
    team_id            UUID NOT NULL REFERENCES iskur_team (id) ON DELETE CASCADE,
    completed_by       UUID REFERENCES app_user (id) ON DELETE SET NULL,
    completed_at       TIMESTAMPTZ NOT NULL,
    output_link        VARCHAR(500),
    output_note        VARCHAR(500),
    CONSTRAINT uq_iskur_group_task_completion UNIQUE (group_task_id, team_id)
);

CREATE INDEX ix_iskur_group_task_completion_team ON iskur_group_task_completion (team_id);

-- "Göreve dönüştür": a person task may come from a coordinator's task; it stays when that task goes.
ALTER TABLE iskur_task ADD COLUMN group_task_id UUID REFERENCES iskur_group_task (id) ON DELETE SET NULL;

CREATE INDEX ix_iskur_task_group_task ON iskur_task (group_task_id);
