-- Sending a peer session's report now marks the session as held. Sessions whose report was sent before that never
-- got the mark, so they were missing from the achievement badges and the held counts. Mark them with the time the
-- first report on them was sent; a session already marked, cancelled or marked as a no-show is left as it is. The
-- achievement back-fill that runs at start-up then gives the badges these sessions reach, without notifications.
UPDATE meeting m
SET held_confirmed_at = sent.first_submitted_at
FROM (SELECT meeting_id, MIN(submitted_at) AS first_submitted_at
      FROM peer_meeting_report
      WHERE status IN ('IN_REVIEW', 'APPROVED')
        AND submitted_at IS NOT NULL
      GROUP BY meeting_id) sent
WHERE sent.meeting_id = m.id
  AND m.held_confirmed_at IS NULL
  AND m.no_show_at IS NULL
  AND m.status <> 'CANCELLED';
