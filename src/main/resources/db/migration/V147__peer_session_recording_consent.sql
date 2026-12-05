-- Recording a peer session needs both people's consent. Each column holds when that side agreed, null until then
-- or after they took it back; meeting.transcribe_requested turns on only while both are set.
ALTER TABLE meeting ADD COLUMN record_consent_mentor_at TIMESTAMPTZ;
ALTER TABLE meeting ADD COLUMN record_consent_mentee_at TIMESTAMPTZ;
