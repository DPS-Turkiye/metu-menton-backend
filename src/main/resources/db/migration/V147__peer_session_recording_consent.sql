-- Recording a peer session needs both people's consent. Each column holds when that side agreed, null until then
-- or after they took it back; meeting.transcribe_requested turns on only while both are set.
ALTER TABLE meeting ADD COLUMN record_consent_mentor_at TIMESTAMPTZ;
ALTER TABLE meeting ADD COLUMN record_consent_mentee_at TIMESTAMPTZ;
-- Either person may stop the bot during the session (what it heard until then is kept) or delete the recording
-- afterwards; the other person sees that it happened.
ALTER TABLE meeting ADD COLUMN recording_stopped_at TIMESTAMPTZ;
ALTER TABLE meeting ADD COLUMN recording_deleted_at TIMESTAMPTZ;
