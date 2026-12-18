-- A peer match books many sessions over time, but only one ahead at a time: the next one can be booked once the
-- current one has ended or been cancelled. A partial unique index cannot say "ahead" (it would need now()), so the
-- old one-session index gives way to a plain index and a trigger. The application checks the same rule first, under
-- the two students' row locks; the trigger is the last guard. It locks the request's row, so two sessions written at
-- once for the same request are checked one after the other. An update that keeps the request and cannot make a
-- not-cancelled session end later (any save that leaves the time alone: notes, bot state, Yapıldı, COMPLETED) can't add
-- a second upcoming session, so it skips the lock: callers hold the meeting row by then, and taking the request after
-- it would invert the order the application locks them in. Reopening or moving a session later takes the lock; the
-- application locks the request first on those paths. clock_timestamp() is the moment of the write, like the
-- application's check after its lock wait, so a session that ended during the wait counts as over on both sides.
DROP INDEX uq_meeting_mentorship_request;

CREATE INDEX idx_meeting_mentorship_request ON meeting (mentorship_request_id)
    WHERE mentorship_request_id IS NOT NULL;

CREATE FUNCTION meeting_one_upcoming_per_request() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF TG_OP = 'UPDATE'
        AND NEW.mentorship_request_id IS NOT DISTINCT FROM OLD.mentorship_request_id
        AND OLD.status <> 'CANCELLED'
        AND NEW.scheduled_at + make_interval(mins => NEW.duration_minutes)
            <= OLD.scheduled_at + make_interval(mins => OLD.duration_minutes) THEN
        RETURN NEW;
    END IF;
    IF NEW.mentorship_request_id IS NULL
        OR NEW.status = 'CANCELLED'
        OR NEW.scheduled_at + make_interval(mins => NEW.duration_minutes) <= clock_timestamp() THEN
        RETURN NEW;
    END IF;
    PERFORM 1 FROM mentorship_request WHERE id = NEW.mentorship_request_id FOR NO KEY UPDATE;
    IF EXISTS (
        SELECT 1
        FROM meeting
        WHERE mentorship_request_id = NEW.mentorship_request_id
          AND id <> NEW.id
          AND status <> 'CANCELLED'
          AND scheduled_at + make_interval(mins => duration_minutes) > clock_timestamp()
    ) THEN
        RAISE EXCEPTION 'mentorship request % already has an upcoming session', NEW.mentorship_request_id
            USING ERRCODE = 'unique_violation', CONSTRAINT = 'meeting_one_upcoming_per_request';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_meeting_one_upcoming_per_request
    BEFORE INSERT OR UPDATE OF mentorship_request_id, status, scheduled_at, duration_minutes ON meeting
    FOR EACH ROW EXECUTE FUNCTION meeting_one_upcoming_per_request();
