-- Face-to-face peer sessions (Trello #137). A peer mentor who also meets in person names where ("Kütüphane, 2. kat");
-- a student who picks face-to-face gets that place on the session. The request keeps the place named when it was sent,
-- so a mentor who clears theirs later still leaves the student somewhere to go, and the meeting keeps its own copy, so a
-- later change to the mentor's place does not move sessions already booked. Online sessions use meeting.meet_link.

ALTER TABLE mentor_profile ADD COLUMN meeting_place VARCHAR(200);
ALTER TABLE mentorship_request ADD COLUMN meeting_place VARCHAR(200);
ALTER TABLE meeting ADD COLUMN place VARCHAR(200);
