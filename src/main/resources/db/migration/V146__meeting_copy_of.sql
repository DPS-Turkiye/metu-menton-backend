-- A guest copy of a meeting (POST /api/meetings/{id}/guests) points at the meeting it was copied from. The Meet link
-- job then gives the copy the original's link instead of making a second Google Meet space for the same session.
-- Removing the original leaves its copies as meetings of their own.

ALTER TABLE meeting ADD COLUMN copy_of_id UUID REFERENCES meeting (id) ON DELETE SET NULL;
CREATE INDEX idx_meeting_copy_of ON meeting (copy_of_id);
