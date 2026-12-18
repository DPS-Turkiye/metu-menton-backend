-- A peer match books many sessions over time, but only one ahead at a time: the next one can be booked once the
-- current one has ended or been cancelled. A partial unique index cannot say "ahead" (it would need now()), so the
-- old one-session index gives way to a plain index and a trigger. The application checks the same rule first, under
-- the two students' row locks; the trigger is the last guard. It locks the request's row, so two sessions written at
-- once for the same request are checked one after the other. An update that leaves the request, status and time as
-- they were (Hibernate writes every column on any save: notes, bot state) is let through without the lock, so it never
-- waits on a request row another transaction holds. now() is the transaction's start: a long transaction can only see
-- a session as still ahead for longer, never miss one.
DROP INDEX uq_meeting_mentorship_request;

CREATE INDEX idx_meeting_mentorship_request ON meeting (mentorship_request_id)
    WHERE mentorship_request_id IS NOT NULL;

CREATE FUNCTION meeting_one_upcoming_per_request() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF TG_OP = 'UPDATE'
        AND NEW.mentorship_request_id IS NOT DISTINCT FROM OLD.mentorship_request_id
        AND NEW.status IS NOT DISTINCT FROM OLD.status
        AND NEW.scheduled_at IS NOT DISTINCT FROM OLD.scheduled_at
        AND NEW.duration_minutes IS NOT DISTINCT FROM OLD.duration_minutes THEN
        RETURN NEW;
    END IF;
    IF NEW.mentorship_request_id IS NULL
        OR NEW.status = 'CANCELLED'
        OR NEW.scheduled_at + make_interval(mins => NEW.duration_minutes) <= now() THEN
        RETURN NEW;
    END IF;
    PERFORM 1 FROM mentorship_request WHERE id = NEW.mentorship_request_id FOR NO KEY UPDATE;
    IF EXISTS (
        SELECT 1
        FROM meeting
        WHERE mentorship_request_id = NEW.mentorship_request_id
          AND id <> NEW.id
          AND status <> 'CANCELLED'
          AND scheduled_at + make_interval(mins => duration_minutes) > now()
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
