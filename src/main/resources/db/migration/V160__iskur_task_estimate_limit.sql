-- One task may take up to a three-day week, 22.5 hours, instead of one 7.5-hour day (23 Dec 2026). The same for
-- the coordinator's weekly tasks, whose estimate is a guide for the leaders. A work day in the log stays 7.5 hours.
ALTER TABLE iskur_task DROP CONSTRAINT chk_iskur_task_estimate;
ALTER TABLE iskur_task ADD CONSTRAINT chk_iskur_task_estimate
    CHECK (estimated_minutes BETWEEN 60 AND 1350 AND estimated_minutes % 30 = 0);

ALTER TABLE iskur_group_task DROP CONSTRAINT chk_iskur_group_task_estimate;
ALTER TABLE iskur_group_task ADD CONSTRAINT chk_iskur_group_task_estimate
    CHECK (estimated_minutes IS NULL
        OR (estimated_minutes BETWEEN 60 AND 1350 AND estimated_minutes % 30 = 0));
