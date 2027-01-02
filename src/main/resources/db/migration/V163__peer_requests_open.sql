-- Whether a peer mentoring program outside İŞKUR takes mentee requests yet: its first semester starts closed, so
-- mentors can sign up and train first, and its coordinator opens it by hand. Every program so far stays open, and an
-- İŞKUR program always takes requests.
ALTER TABLE program ADD COLUMN peer_requests_open BOOLEAN NOT NULL DEFAULT TRUE;
