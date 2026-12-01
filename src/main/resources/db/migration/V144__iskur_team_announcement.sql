-- "Ekipleri duyur": the team an intern was last told about, by bell and e-mail. Placing tells nobody; the coordinator
-- announces when the teams are settled. A table of its own rather than columns on iskur_placement, because a placement
-- is deleted when the intern is taken out, and being put back in the same team must not tell them again.

CREATE TABLE iskur_team_announcement (
    id              UUID PRIMARY KEY,
    program_id      UUID NOT NULL REFERENCES program (id) ON DELETE CASCADE,
    user_id         UUID NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    team_id         UUID REFERENCES iskur_team (id) ON DELETE SET NULL,
    announced_by    UUID REFERENCES app_user (id) ON DELETE SET NULL,
    announced_at    TIMESTAMPTZ NOT NULL,
    mail_id         UUID,
    mail_failed_at  TIMESTAMPTZ,
    CONSTRAINT uq_iskur_team_announcement UNIQUE (program_id, user_id),
    CONSTRAINT chk_iskur_team_announcement_mail CHECK (mail_failed_at IS NULL OR mail_id IS NOT NULL)
);

CREATE INDEX ix_iskur_team_announcement_user ON iskur_team_announcement (user_id);
CREATE INDEX ix_iskur_team_announcement_team ON iskur_team_announcement (team_id);
CREATE INDEX ix_iskur_team_announcement_announced_by ON iskur_team_announcement (announced_by);
CREATE UNIQUE INDEX uq_iskur_team_announcement_mail ON iskur_team_announcement (mail_id);
