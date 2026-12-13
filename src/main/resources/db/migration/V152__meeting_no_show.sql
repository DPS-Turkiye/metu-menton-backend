-- The mentor's "Gelmedi": the mentee did not come to a session that started. It sits next to held_confirmed_at, not
-- in meeting.status, because other code switches on that status. A session is held or a no-show, never both.
-- Additive: older code leaves the column empty.
ALTER TABLE meeting ADD COLUMN no_show_at TIMESTAMPTZ;

ALTER TABLE meeting ADD CONSTRAINT chk_meeting_held_or_no_show
    CHECK (held_confirmed_at IS NULL OR no_show_at IS NULL);
