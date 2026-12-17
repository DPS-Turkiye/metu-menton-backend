# Configuration

All settings are environment variables, read by `src/main/resources/application.yml`. Locally they come from
`.env` (copy `.env.example`, which documents each one and holds safe local defaults); in production from the
server's environment. A new setting goes into `.env.example` with a safe default.

Never commit `.env`: it holds real keys.

## Core

| Variable | Purpose |
|---|---|
| `APP_EDITION` | `TEKNOKENT` or `ODTU`, required: a missing, blank or unknown value stops the app. |
| `SPRING_PROFILES_ACTIVE` | `dev` locally (CORS allows any localhost port). |
| `SERVER_PORT`, `APP_PORT` | Port inside the container, and on the host for compose. |
| `SESSION_SIGNING_KEY` | Signs the browser's session cookie (HS256), 32+ bytes. Empty turns sessions off, and the browser cannot sign in. Changing it ends every session once. |
| `SESSION_TTL` | How long a session cookie is good for (default `12h`). |
| `BROWSER_ALLOWED_ORIGINS` | The frontend's exact origins, comma-separated: CORS with credentials, and the Origin check on state-changing calls that use the session cookie. |
| `SWAGGER_ENABLED` | `true` serves the API docs at `/api/docs`. Off in production. |
| `APP_PUBLIC_URL` | The frontend's address, used in e-mail links. |
| `APP_VERSION` | Set by the deploy workflow on released images (`--build-arg APP_VERSION=<tag>`); a release refuses placeholder secrets even on the `dev` profile, and any build outside `dev` refuses them too. |

## Data

| Variable | Purpose |
|---|---|
| `DATABASE_HOST`, `DATABASE_PORT`, `DATABASE_NAME`, `DATABASE_USERNAME`, `DATABASE_PASSWORD` | PostgreSQL. |
| `DATABASE_POOL_SIZE` | Connections per instance; keep (instances × this) under the database's limit. |
| `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD` | Redis (no password in compose; set one in production). |
| `AWS_REGION`, `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY` | SES (when it is the mail transport), and S3 unless the `AWS_S3_*` ones below are set. |
| `AWS_S3_BUCKET` | Where files are stored; empty leaves storage unconfigured. |
| `AWS_S3_ENDPOINT` | An S3-compatible store (MinIO) instead of AWS S3; path-style, and needs its own keys. `APP_EDITION=ODTU` refuses to start with a bucket and no such endpoint. |
| `AWS_S3_PUBLIC_ENDPOINT` | The address presigned links are signed for, when the browser cannot reach `AWS_S3_ENDPOINT`; empty uses that. |
| `AWS_S3_REGION`, `AWS_S3_ACCESS_KEY_ID`, `AWS_S3_SECRET_ACCESS_KEY` | The store's own region and keys. Empty falls back to `AWS_REGION`, and, only with no endpoint, to the `AWS_*` keys: an S3-compatible store never gets the AWS ones. |

## E-mail

`MailService` sends every e-mail (Office Hours steps, reminders, invitations, password resets) through one
transport, chosen at start-up. A failed send is logged and never fails the request that caused it.

| Variable | Purpose |
|---|---|
| `APP_MAIL_TRANSPORT` | `ses` (the default; empty means `ses` too), `smtp`, `log` or `off`. Anything else stops the start-up. |
| `MAIL_FROM` | The sender address. With `ses`, empty sends no e-mail. With `smtp` it is required. |
| `MAIL_FROM_NAME` | The display name in front of `MAIL_FROM` (default `hocam`), so inboxes show "hocam <address>". Empty sends the bare address. |
| `MAIL_REPLY_TO` | Where replies go. Empty: back to `MAIL_FROM`. An address the mail library refuses stops the start-up, since every mail would fail. |
| `MAIL_UNSUBSCRIBE_SECRET` | Signs the unsubscribe link in mail. Empty uses `REALTIME_TOKEN_SECRET`. Changing it breaks the links in mail already sent. |
| `MAIL_SKIP_DOMAINS` | Comma-separated domains that never get mail, exact match. The default is the test accounts' `hocam-test.metu.edu.tr`, whose made-up addresses would only bounce. |
| `SMTP_HOST` | The mail server, a host name or IP address alone. Required with `smtp`. |
| `SMTP_PORT` | When empty: `587`, or `465` with `SMTP_TLS=implicit`. |
| `SMTP_USERNAME`, `SMTP_PASSWORD` | The login; set both, or neither for a server that accepts this machine without one. A login needs `SMTP_STARTTLS=required` or `SMTP_TLS=implicit`. The password is never logged. |
| `SMTP_TLS` | `starttls` (the default): a plain connection that upgrades, usually port 587 or 25. `implicit`: TLS from the first byte, usually port 465. |
| `SMTP_STARTTLS` | Only with `SMTP_TLS=starttls`. `required` (the default): encrypted, or not sent. `optional`: encrypted when the server offers it. `off`: plain. |

**Which mails can be turned off.** Account mails always go: e-mail verification, password reset, a coordinator's
account and invitations, the mentor-pool invitation and a team code. Every other mail to an account follows its
notification preferences: the "E-posta bildirimleri" switch, which the unsubscribe link turns off, and the switch for
its kind (messages and channel posts: Mesajlar; peer matches, cancellations and office-hours steps: Görüşme
değişiklikleri; the office-hours reminder: Görüşme hatırlatmaları). Such a mail ends with an unsubscribe link and
carries `List-Unsubscribe` and `List-Unsubscribe-Post: List-Unsubscribe=One-Click` (RFC 8058); both point at the site
(`APP_PUBLIC_URL`), whose `/api/email-center/unsubscribe` route passes the request on to the API. Office-hours mail to
someone with no account (a Moodle-only person) has no preferences to follow, so it always goes.

- **`ses`** is Amazon SES with the `AWS_*` region and keys above, exactly as before the setting existed.
- **`smtp`** is for a deployment with its own mail server (ODTÜ). A missing `SMTP_HOST` or `MAIL_FROM`, half a
  login, or a bad port, `SMTP_TLS` or `SMTP_STARTTLS` value stops the start-up with a message naming the variable.
  So does a login over STARTTLS that is `optional` or `off`, because it could cross the network unencrypted;
  without a login those two only log a warning. Connecting, each answer from the server and each write time out
  after 10 seconds. The server's certificate must match `SMTP_HOST` and be trusted by the JVM. A failure is logged
  with the recipient's domain and the server's reply code, never the address.
- **`log`** sends nothing and logs each mail's subject and the recipient's domain, never the text or the full
  address. For development; it works without `MAIL_FROM`.
- **`off`** sends nothing and says so once at start-up. The app behaves as it does with an empty `MAIL_FROM`.

### What to ask the mail server's owner (ODTÜ)

1. **Host and port** of the SMTP server this machine may use.
2. **TLS:** STARTTLS (port 587 or 25) or TLS from the first byte (port 465)? Is its certificate issued for that
   host name by a public CA? If not, we need the CA certificate to add to the server's trust store.
3. **Login:** a username and password for Menton, or is this server's IP address allowed without one? If by
   address: which address must we send from?
4. **The allowed sender:** which From address may Menton use (such as `noreply@…metu.edu.tr`), and may it carry a
   display name ("ODTÜ Menton")? Where do replies and bounces to it go?
5. **Sending limits:** messages per minute, hour and day, and recipients per message. Menton sends one recipient
   per message, two at a time.
6. **SPF and DKIM** for the sender's domain: is this mail server already in the domain's SPF record, and does it
   sign with DKIM? Is there a DMARC policy? Without these, mail to addresses outside ODTÜ lands in spam.
7. **Network:** is the mail server reachable from Menton's server (firewall rule for the port)?

## Sign-in

| Variable | Purpose |
|---|---|
| `FIREBASE_PROJECT_ID`, `FIREBASE_CREDENTIALS_JSON` | Firebase Auth and push; the service-account JSON on one line. |
| `REGISTRATION_ALLOWED_EMAIL_DOMAINS` | Comma-separated domains allowed to sign up (subdomains count); empty allows any. |
| `APP_BOOTSTRAP_STAFF` | `ROLE:email:firebaseUid` entries, comma-separated (`ADMIN` or `COORDINATOR`): staff accounts created at startup when neither the uid nor the address has a row yet. Never changes an existing row; a malformed entry stops the startup with nothing created. |
| `INSTITUTION_LOGIN_DEV_STUB` | `true` replaces the ODTÜ login with a persona picker. Local only. |
| `OTG_LOGIN_ENABLED`, `OTG_ISSUER`, `OTG_USERINFO_URL`, `OTG_CLIENT_ID`, `OTG_CLIENT_SECRET`, `OTG_REDIRECT_URI` | "OTG ile giriş yap". The secret is server-side only. |
| `CAS_LOGIN_ENABLED`, `CAS_BASE_URL`, `CAS_SERVICE_URL`, `CAS_VERSION`, `CAS_EMAIL_DOMAINS` | "ODTÜ ile giriş yap" over CAS, ODTÜ edition only. Off by default; once on, a missing or non-https address stops start-up. See [ODTÜ CAS login](odtu-cas-login.md). |
| `CAS_ATTR_ID`, `CAS_ATTR_EMAIL`, `CAS_ATTR_NAME`, `CAS_ATTR_KIND`, `CAS_ATTR_DEPARTMENT`, `CAS_ATTR_FACULTY`, `CAS_KIND_STUDENT`, `CAS_KIND_ACADEMIC`, `CAS_KIND_STAFF` | Which CAS attribute holds what, and which values mark a student, an academic or other staff. |
| `OFFICE_HOURS_ENABLED` | `true` opens Office Hours. Unset or anything else keeps it "coming soon": its endpoints (`/api/office-hours/**`, a program's `office-hours` and `academics`) answer only the admin, and anyone else signed in gets 403 `OFFICE_HOURS_COMING_SOON` (`OfficeHoursComingSoonFilter`). The web's `OFFICE_HOURS_ENABLED` must match. |
| `LTI_PLATFORM_ISSUER`, `LTI_CLIENT_ID`, `LTI_DEPLOYMENT_IDS`, `LTI_PLATFORM_AUTH_URL`, `LTI_PLATFORM_JWKS_URL`, `LTI_TOOL_LAUNCH_URL`, `LTI_TOOL_PRIVATE_KEY` | Office hours from Moodle over LTI 1.3; an empty issuer keeps LTI off. Once LTI is configured, an empty `LTI_TOOL_PRIVATE_KEY` stops start-up outside the `dev` profile. |

## AI

| Variable | Purpose |
|---|---|
| `AI_PROVIDER` | `openai` (default) or `openrouter`; anything else stops start-up. |
| `OPENAI_API_KEY`, `OPENAI_BASE_URL`, `OPENAI_MODEL`, `OPENAI_EMBEDDING_MODEL` | OpenAI. |
| `OPENROUTER_API_KEY`, `OPENROUTER_BASE_URL`, `OPENROUTER_MODEL`, `OPENROUTER_REPORT_MODEL`, `OPENROUTER_EMBEDDING_MODEL`, `OPENROUTER_APP_NAME` | OpenRouter. |
| `AI_PROFILE_PARSING_ENABLED`, `AI_SYLLABUS_ENABLED`, `AI_MATCHING_ENABLED`, `AI_MEETING_REPORT_ENABLED`, `AI_TASK_HANDOVER_ENABLED` | Per-feature switches; unset follows the edition: on in TEKNOKENT, off in ODTU. ODTU may set only `AI_MEETING_REPORT_ENABLED=true`; any other `true` stops start-up (see [AI features](ai.md)). |
| `MATCHING_PGVECTOR_ENABLED` | Use the pgvector shortlist before ranking; unset follows AI matching (locked off in ODTU). |
| `TESSERACT_EXECUTABLE`, `TESSERACT_LANGUAGES`, `TESSERACT_TIMEOUT_SECONDS` | Local OCR for scanned PDFs; the image ships Turkish and English. |

## Meetings, realtime and notifications

| Variable | Purpose |
|---|---|
| `GOOGLE_MEET_ENABLED`, `GOOGLE_MEET_CREDENTIALS_JSON`, `GOOGLE_MEET_USER`, `GOOGLE_MEET_ACCESS_TYPE`, `GOOGLE_MEET_INTERVAL_MS` | `true` gives upcoming online meetings without a link a Google Meet link, made by the Workspace account `GOOGLE_MEET_USER`; face-to-face sessions are skipped. Off by default. |
| `GOOGLE_MEET_OAUTH_CLIENT_ID`, `GOOGLE_MEET_OAUTH_CLIENT_SECRET`, `GOOGLE_MEET_OAUTH_REFRESH_TOKEN` | Instead of a Workspace: a personal Google account makes the links. It allowed the OAuth client the `meetings.space.created` scope once; set all three. Any one of them set means OAuth: the service account (`GOOGLE_MEET_CREDENTIALS_JSON`) is then not used, and a missing one stops the start with an error naming the OAuth keys. The OAuth app must be published ("In production"): while it is in Testing, Google expires the refresh token after 7 days. |
| `MEETING_PROVIDER_BASE_URL`, `MEETING_PROVIDER_API_KEY` | The meeting bot provider. Either blank: the transcript bot job does nothing. |
| `MEETING_PROVIDER_BOT_LANGUAGE` | The language the bot transcribes in (default `tr`). Blank lets the provider detect it. The bot never asks the provider to record audio or video. |
| `PEER_RECORDING_ENABLED`, `PEER_RECORDING_RETENTION_DAYS`, `PEER_RECORDING_DAYS`, `PEER_RECORDING_HOURS` | ODTU: `true` lets the two people of an online peer session agree to record it (off by default; also needs the transcript bot and its provider). A recording's transcript and AI meeting report are deleted this many days after the session (90). Only a session that falls wholly inside the bot host's days and hours, Istanbul time, can be recorded (`MON-FRI`, `08:00-21:00`). At ODTU the bot joins, and a transcript is kept for, only a peer session both people agreed to record. |
| `MEETING_TRANSCRIPT_BOT_ENABLED`, `MEETING_TRANSCRIPT_BOT_INTERVAL_MS`, `MEETING_TRANSCRIPT_BOT_MAX_CONCURRENT` | The transcript bot job (off unless `true`) and how many bots may run at once (1). |
| `REALTIME_TOKEN_SECRET`, `REALTIME_TOKEN_TTL_SECONDS`, `REALTIME_ALLOWED_ORIGINS` | WebSocket tokens and allowed origins. |
| `REALTIME_DOCUMENT_TTL_HOURS`, `REALTIME_SEED_LOCK_SECONDS` | The live meeting note kept in Redis. |
| `NOTIFICATION_REMINDERS_ENABLED`, `NOTIFICATION_REMINDERS_INTERVAL_MS` | The reminder job. |
