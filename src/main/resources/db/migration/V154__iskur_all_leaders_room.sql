-- Liderler odası · Bütün liderler: one channel per program for every team leader and the program's coordinators. Like
-- Genel Duyurular it belongs to the program, not to a unit or team, so it has none of their ids and there is at most
-- one per program. It is muted with the unit leaders' room switch, so the mute kinds stay as they are.

ALTER TABLE iskur_channel DROP CONSTRAINT chk_iskur_channel_kind;
ALTER TABLE iskur_channel ADD CONSTRAINT chk_iskur_channel_kind
    CHECK (kind IN ('ANNOUNCEMENTS', 'UNIT', 'ALL_LEADERS', 'LEADERS', 'TEAM', 'LEADER_DIRECT'));

ALTER TABLE iskur_channel DROP CONSTRAINT chk_iskur_channel_shape;
ALTER TABLE iskur_channel ADD CONSTRAINT chk_iskur_channel_shape CHECK (
    (kind IN ('ANNOUNCEMENTS', 'ALL_LEADERS') AND unit_id IS NULL AND team_id IS NULL AND leader_id IS NULL
        AND member_id IS NULL)
    OR (kind IN ('UNIT', 'LEADERS') AND unit_id IS NOT NULL AND team_id IS NULL AND leader_id IS NULL
        AND member_id IS NULL)
    OR (kind = 'TEAM' AND team_id IS NOT NULL AND unit_id IS NULL AND leader_id IS NULL AND member_id IS NULL)
    OR (kind = 'LEADER_DIRECT' AND leader_id IS NOT NULL AND member_id IS NOT NULL AND leader_id <> member_id
        AND unit_id IS NULL AND team_id IS NULL));

CREATE UNIQUE INDEX uq_iskur_channel_all_leaders ON iskur_channel (program_id) WHERE kind = 'ALL_LEADERS';
