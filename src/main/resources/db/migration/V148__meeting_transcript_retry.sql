-- A transcript the provider could not hand over when the bot left is asked for again with growing waits, for about
-- five days after the session. transcript_retry_at is when the next try is due (null when none is waiting),
-- transcript_attempts how many tries failed so far, and transcript_failed_at when the tries were given up.
ALTER TABLE meeting ADD COLUMN transcript_retry_at TIMESTAMPTZ;
ALTER TABLE meeting ADD COLUMN transcript_attempts INTEGER NOT NULL DEFAULT 0;
ALTER TABLE meeting ADD COLUMN transcript_failed_at TIMESTAMPTZ;
CREATE INDEX ix_meeting_transcript_retry_at ON meeting (transcript_retry_at) WHERE transcript_retry_at IS NOT NULL;
