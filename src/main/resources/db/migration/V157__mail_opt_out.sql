-- One switch for every e-mail that can be turned off; the unsubscribe link in such a mail turns it off.
ALTER TABLE notification_preference ADD COLUMN emails BOOLEAN NOT NULL DEFAULT TRUE;

-- A queued mail that can be turned off names its account and kind, so it is checked again when it is sent and
-- carries that account's unsubscribe link. Account mails and mail to people without an account leave both empty.
ALTER TABLE office_hours_mail_outbox ADD COLUMN recipient_id UUID;
ALTER TABLE office_hours_mail_outbox ADD COLUMN category VARCHAR(32);
ALTER TABLE office_hours_mail_outbox ADD CONSTRAINT fk_office_hours_mail_outbox_recipient
    FOREIGN KEY (recipient_id) REFERENCES app_user(id) ON DELETE CASCADE;
-- For that cascade and for erasing an account's queued mail.
CREATE INDEX idx_office_hours_mail_outbox_recipient ON office_hours_mail_outbox (recipient_id);
