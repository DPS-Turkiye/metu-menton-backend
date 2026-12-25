# Security

## Who is calling

The browser calls the API itself (its own host next to the site's, e.g. `api.<site>`); there is no proxy and no shared credential.
`FirebaseBearerFilter` decides who is calling from one of these, and the caller is always that account:

| Credential | Where it comes from | Reaches |
|---|---|---|
| **Firebase ID token** (`Authorization: Bearer ...`) | The Firebase sign-in in the browser. Used to start a session, and on its own before an account exists (`/api/auth/register/**`, `/api/onboarding/**`, the sign-up CV preview). | Everything the account may do. |
| **Session cookie** `__Host-menton_session` | `POST /api/auth/session` with a Firebase token, once per sign-in (`AuthSessionController`, `SessionTokenService`). An HS256 JWT this server signs with `SESSION_SIGNING_KEY`: account id, when the person signed in, 12 h (`SESSION_TTL`). HttpOnly, Secure, `SameSite=Lax`, host-only; with "remember me" it outlives the browser, without it it ends with the browser. | The same as the token. |
| **Office-hours cookie** `__Host-menton_office_hours` | A verified LTI launch from Moodle (`POST /api/lti/launch`). HttpOnly, Secure, `SameSite=None`, `Partitioned` (the pages open in Moodle's iframe), 8 h. | Only `/api/office-hours/users/{own id}/**` and `/api/office-hours/session` (`ROLE_OFFICE_HOURS`). It never passes for a Menton session, nor the other way round. |

- **The session cannot renew itself.** Only a Firebase token buys one. When it expires the API answers 401, and the
  frontend trades the browser's Firebase sign-in for a new one and repeats the call. Someone signed in before the
  session cookie existed carries on the same way.
- **On every request** the account is looked up by id. A deleted account, or a sign-in older than the account's
  "end all sign-ins" (`POST /api/users/{id}/sign-ins/revoke`), is refused with 401. A session cookie is also
  cleared. This applies to the Firebase token and the cookie alike: a Firebase token issued before the revoke no
  longer buys a session.
- **Not approved yet:** an account awaiting approval reaches only what onboarding needs (its status, language,
  own profile and onboarding paths).
- **Nobody signed in:** a protected path answers 401, never 403, so the frontend can tell "start a session" from a
  refusal.
- **Signing out:** `DELETE /api/auth/session` clears the cookie. Anyone may call it, even on a session that has
  already ended.

`CurrentActor.resolve(...)` is the one way a controller gets the caller, and for a signed-in request it is always the
signed-in account. An `actorId` left in a body or query is not used to decide who is acting. Ids in a path or body
only say *which* of the caller's things is meant, and the services refuse ids the caller has no reach over (see
below). Controllers never treat a request id as the caller.

### Cross-site requests

- **CORS** (`SecurityConfig.corsConfigurationSource`): one configuration for `/api/**`. Credentials are allowed
  for the exact origins in `BROWSER_ALLOWED_ORIGINS` (`app.browser.allowed-origins`), and there are no wildcards
  outside the `dev`/`local` profiles (any localhost port there). The allowed headers are `Authorization` and
  `Content-Type`. The exposed headers are `Retry-After` and the mentor recommendation's `X-Matching-*` and
  `X-Recommendation-Generated-At`.
- **CSRF:** `SameSite=Lax` keeps the cookie off most cross-site requests. A state-changing request (anything but
  GET, HEAD and OPTIONS) that rides on the cookie must also send an `Origin` from that same list, or it is refused.
  Sibling hosts under the same registrable domain count as the same site for SameSite (on a temporary `*.sslip.io` name,
  every other `sslip.io` host does), and this check keeps them out too. The
  office-hours cookie is `SameSite=None`, so its state changes must come from the app's origin as well. Requests
  with a bearer token carry no ambient credential and are not origin-checked.

### Signed-out paths

Public (`SecurityConfig`):

- `/api/health`
- `/api/lti/jwks`
- `/ws/**`: the WebSocket checks its own short-lived room token from `POST /api/realtime/token`, which is minted
  only for the caller and their own team. An account without a team (ODTÜ's students and coordinators) gets a token
  that opens no meeting room; the İŞKUR channels check the person themselves.
- Swagger, when enabled.
- Password reset (one answer for known and unknown addresses, rate-limited).
- The invite-code check.
- The one-click unsubscribe link (`POST /api/email-center/unsubscribe?token=…`): the token is the account id and an
  HMAC of it (`MailUnsubscribeTokens`, keyed from `MAIL_UNSUBSCRIBE_SECRET` or the realtime secret), so it cannot be
  made up for someone else. It only turns that account's optional e-mail off, never anything else, and only on POST,
  so a mail scanner that opens the link changes nothing.
- The AI feature list.
- The sign-up picker's program names.
- Which institution logins are on (`GET /api/auth/institution/providers`, ids only), for the login page.
- An office-hours calendar link (`/api/office-hours/calendar-feeds/{token}`), fetched by a calendar server: the token is
  the proof. Getting or resetting a link needs the person's own office-hours session.

Two sign-in flows also start signed out:

- **LTI 1.3** from Moodle (ODTÜClass) for office hours: `GET|POST /api/lti/login` and `POST /api/lti/launch`. The
  browser makes these itself: the frontend's `/lti/login` and `/lti/launch` forward Moodle's form with a 307. The
  launch is signed by the platform, the nonce is single-use, the platform's keys come from its JWKS, and the
  answer is a redirect to the course page or the launch-error page.
- **OTG** (ODTÜ Teknokent Girişimcilik) over OpenID Connect with PKCE, and **ODTÜ CAS** the same way: `/api/auth/institution/{provider}/start`
  sets `__Host-menton_institution_login` (HttpOnly, Secure, Lax, 10 min) holding the provider and state.
  `.../complete` accepts the callback only from the browser holding that binding (constant-time compare), clears
  it and any Menton session whatever the outcome, and trades the one-time code for a Firebase custom token in the
  same call.

Other sign-ins:

- **Firebase** sign-up and sign-in (e-mail/password, invite links). Linking a login to an existing row by e-mail
  requires a verified address; admin and coordinator rows are never claimed that way.
- **ODTÜ CAS** (`CAS_LOGIN_ENABLED=true`, ODTÜ edition), through the institution sign-in above: the ticket is checked server-side under a service URL that
  carries the single-use state, the answer is parsed with document types off, and the address must be under
  `CAS_EMAIL_DOMAINS`. See [ODTÜ CAS login](odtu-cas-login.md).
- **Dev persona picker** (`INSTITUTION_LOGIN_DEV_STUB=true`): local only, never on a shared server.

## What a caller may do

Authorization lives in the services, checked against the resolved caller:

- **Admins**: `AdminAccess.requireAdmin` is the single admin check. Only an *approved* admin passes; anyone else
  gets 403.
- **Coordinators** act only on the programs they created or were added to, and on startups in those programs
  (`ProgramCoordination`, `StartupAccessService`). Coordinating one program gives no access to another's startups.
- **Mentors** see a startup's files while they have a live request with it or an ongoing mentorship
  (`PersonAccessService` rules).
- **Team members** see their own startup's data; a person's profile is visible to people related to them.
  The member list answers the startup profile's audience (`StartupAccessService.requireTeamStaffOrMentor`);
  only the team and its staff get the e-mails, a mentor gets the list without them.
- **Meetings**: two meetings form one room only when they share the Meet code *and* the start time. A mentor's
  personal Meet room is therefore not shared across teams or dates. Only participants of the current session on a
  code may use its assistant (live transcript, stop, report). A team member may update notes and mark a meeting
  done; changing the link, the recording choice or the status, and deleting, are for the mentor or an admin.
- **Mentors' calendars**: availability rules and slots are changed only by the mentor they belong to.
- **`/api/admin/**`** needs `ROLE_ADMIN` in the security chain as well, a second lock on top of each service's
  own check.
- **Lists with no scope named** (meetings, mentorships, requests, action items) are the caller's own: their
  team's, or their own as a mentor when that is their primary side.

## Abuse limits

- **Rate limits** (`RateLimitingFilter`, `RateLimitingConfig`): a general budget per caller and smaller ones for the
  AI-heavy paths (CV parse, syllabus and weekly-program reads). Decisions are atomic in Redis (one Lua script), with
  a bounded in-memory fallback when Redis is down.
- **Sign-in starts** (an institution sign-in: CAS, OTG, the dev stub; and Moodle's LTI login) are budgeted per address,
  120 a minute: each start stores a state, and a whole lecture hall may start at once behind one campus address.
- **CV preview** before an account exists needs a verified e-mail and also spends a per-IP budget.
- **OCR** runs on at most 10 pages of a PDF; uploads are size-limited per document kind; transcript and report
  uploads are checked for size before they are read.
- **Client IP** is the last `X-Forwarded-For` entry, which the reverse proxy in front (Caddy) sets
  (`RateLimitingFilter.clientAddress`); the first entry and `X-Real-IP` are whatever the caller wrote. Every
  per-address budget uses it. The app port must accept traffic only from that proxy; reached directly, the header can
  be forged and the per-IP limits bypassed.

## Uploads and downloads

`DocumentService` checks each file's kind, size, extension, content type and magic bytes (PDF header and trailer,
image signatures), rejects archives with executables and zip bombs in Office files, and stores under generated S3
keys. Every download is an attachment with `X-Content-Type-Options: nosniff` and `Cache-Control: no-store`.

The one exception is a profile photo (`GET /api/users/{id}/photo`, proxy-only), which an `<img>` draws inline. It
is a fresh PNG or JPEG of at most 256 px, or a small WebP rewritten without its EXIF and XMP chunks; no metadata
leaves and the stored original is not changed. At most four photos are decoded at once. It goes out with `nosniff`, a sandbox policy and `Cache-Control: private, max-age=600`.
`PersonPhotoService.canSeePhoto` decides who sees it: the person and approved admins; anyone who may open the
person's profile; approved coordinators of a running program the person is in; approved people sharing a running program
with them. Pending, rejected and deleted accounts get less, and every refusal is the same 404.
CSV and XLSX exports escape cells that a spreadsheet would run as formulas.

## Secrets

- `.env` holds real credentials and is git-ignored; `.env.example` is the template with safe local defaults.
- A released image (`APP_VERSION` set by the deploy workflow) refuses to start while `DATABASE_PASSWORD`,
  `REALTIME_TOKEN_SECRET` or `SESSION_SIGNING_KEY` is still a placeholder (`PlaceholderSecretCheck`).
- `SESSION_SIGNING_KEY` must be 32 bytes or more; without it sessions are off (`POST /api/auth/session` answers
  503) and the browser cannot sign in. Anyone holding it can sign a session for any account, so it is the most
  valuable secret in the deployment. Changing it ends every session once; people carry on from their Firebase
  sign-in without typing a password. Each deployment (Teknokent, ODTÜ) has its own key.
- Once LTI is configured, the backend refuses to start without `LTI_TOOL_PRIVATE_KEY` unless `dev` is its only profile: a
  throwaway key would change on every restart and break the launches Moodle signs (`LtiToolKeys`).
- Swagger is off unless `SWAGGER_ENABLED=true`; keep it off in production, where the API map would be public.
- Error responses carry a translated message and a stable `code`, never a stack trace, SQL or an outside provider's
  message.

## Reporting a problem

Tell the team privately before opening an issue or a PR that describes a vulnerability.
