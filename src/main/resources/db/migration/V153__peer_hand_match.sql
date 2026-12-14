-- A coordinator's hand match of a peer pair: the request keeps who made the match, and the time the
-- coordinator proposes for its first session is a meeting proposal tied to that request, so confirming it books the
-- session on the match. Additive: older code leaves both columns empty.
ALTER TABLE mentorship_request
    ADD COLUMN matched_by_id UUID REFERENCES app_user (id) ON DELETE SET NULL;

ALTER TABLE meeting_proposal
    ADD COLUMN mentorship_request_id UUID REFERENCES mentorship_request (id) ON DELETE CASCADE;

CREATE INDEX idx_meeting_proposal_mentorship_request ON meeting_proposal (mentorship_request_id)
    WHERE mentorship_request_id IS NOT NULL;
