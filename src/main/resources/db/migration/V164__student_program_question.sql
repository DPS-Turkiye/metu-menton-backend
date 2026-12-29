-- A student whose ODTÜ login made the account while a peer mentoring program outside İŞKUR runs joins no program until
-- they say whether they are an İŞKUR student. The flag marks who is still to answer; everyone so far is not asked, and
-- a student an admin took out of their program is not either.
ALTER TABLE app_user ADD COLUMN program_question_open BOOLEAN NOT NULL DEFAULT FALSE;
