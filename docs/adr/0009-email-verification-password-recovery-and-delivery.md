# ADR 0009: Email verification, password recovery and SMTP delivery (OP-05.5B)

- Date: 2026-12-11
- Status: Accepted
- Extends ADRs 0004–0008; supersedes ADR 0008's unavailable-only delivery behavior
  when SMTP is explicitly enabled. Applies only to Identity Service.

## Delivery and trusted links

Spring Boot's managed spring-boot-starter-mail is the only new dependency. SMTP
uses JavaMailSender and MimeMessageHelper with UTF-8 multipart plain-text/HTML
alternatives. See the official [Boot mail configuration](https://docs.spring.io/spring-boot/reference/io/email.html)
and [MIME helper documentation](https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/mail/javamail/MimeMessageHelper.html).
No provider API, SMTP service, infrastructure or Compose configuration is added.

Delivery is opt-in (IDENTITY_EMAIL_ENABLED=false by default). SMTP authentication,
mandatory STARTTLS or implicit TLS, certificate hostname checking, and bounded
connection/read/write timeouts are configurable. Outside explicit local-dev,
enabled mail requires SMTP authentication, nonblank credentials, encryption and
an HTTPS frontend URL. Mail debugging is disabled; exceptions and logs never
include message bodies, credentials, hashes or tokenized URLs. Disabled auth mail
is not sent; the invitation adapter remains unavailable/503 when SMTP is disabled.

Links use only the configured frontend base URI, never request Host/forwarded
headers. Userinfo, query strings, fragments and non-HTTP(S) base URLs are rejected.
Security tokens are in URL fragments, not query strings, to avoid sending them to
HTTP servers and Referer headers. Future frontend pages must read the fragment,
POST tokens in JSON, remove fragments from browser history, use no-referrer policy,
avoid third-party scripts/analytics and never log request bodies or tokens. GET
links must not consume tokens: email scanners can follow links. Frontend pages
remain unimplemented; manual API checks use tokens from controlled email delivery.

## Templates

Resources at templates/email/{verification,password-reset,invitation,password-changed}.{html,txt}
provide four minimal OpsPilot messages with inline responsive layout, plain text,
CTA, UTC expiration/security instructions and no remote assets or tracking.
Password-changed notification has no token/expiry and directs the user to sign in
or request recovery if unexpected. Invitation messages include organization,
inviter display name, role, link and expiration. Subjects are fixed, addresses are
validated, and all dynamic HTML values (including attributes) are escaped.
Substitution is one pass, so user values cannot become template instructions.
Plain text preserves literal user text without interpreting HTML.

## Commit boundaries and recovery

A bounded in-memory executor has two workers and 100 queued tasks. Registration
writes its user, credential account and verification request atomically; SMTP is
scheduled only after commit. Password reset schedules its security notification
after commit. SMTP failure or a full delivery queue cannot undo either successful
operation. Only fixed, sanitized warnings are logged. No message body or raw token
is persisted for delivery. Process loss, queue rejection or SMTP failure can lose
mail, and exactly-once delivery is not claimed. SMTP calls never run under database
locks. Tokens and jobs exist transiently in process memory until work completes.

Resend-verification and forgot-password perform rate limiting and enqueue the same
work for every syntactically valid email, returning the same 202 response before
account lookup, token issuance or SMTP. Workers independently check eligibility
under the user lock and schedule delivery after their transaction commits. This
avoids account-specific SMTP/database latency and errors in HTTP responses; it is
not a claim of perfect timing indistinguishability under every load. Queue rejection
returns a generic 503 regardless of account existence. No permanent lockout occurs.

When SMTP is enabled, SmtpInvitationDelivery reuses the existing InvitationDelivery
interface. It captures trusted row/display data in the invitation transaction and
schedules SMTP only after commit. Creation/resend returns committed metadata;
post-commit failure leaves a valid PENDING invitation. An authorized administrator
must resend to generate a replacement, atomically invalidating the previous hash.
Concurrent invitation operations, inviter revalidation, email ownership gates and
RBAC are unchanged. The disabled adapter still fails before commit, preserving
existing safe rollback behavior. An SMTP send that succeeds before a later process
failure may be duplicated by an operator retry; use only the latest valid token.

Future work should move delivery to the Notification Service through Kafka and a
transactional outbox with bounded retries, dead letters and idempotent consumers.
Before persisting delivery payloads, design managed encryption/secret handling:
raw tokens must not enter a plaintext outbox. This milestone adds no Kafka,
durable queue, encryption framework, automatic retries or Notification Service.

## Verification persistence and concurrency

Existing verifications.value_hash uniqueness and (identifier,type) index support
hash lookup and replacement. Any future email-change implementation must invalidate
both token purposes under the same user lock before changing the address. New
recovery identifiers contain user UUID strings,
not emails; this preserves the approved generic table and avoids storing another
email copy. No V7 or changes to applied migrations are needed. Historical generic
verification fixtures remain valid, but only UUID-bound tokens issued by these
flows can be consumed through the new APIs.

All issuance and consumption serialize on the user's existing pessimistic lock.
A scalar owner/identifier lookup precedes locking; entities are re-read after the
lock to avoid cached pre-lock state. Issuance marks all prior unconsumed tokens of
that type consumed before inserting a replacement. Tokens use the existing 32-byte
SecureRandom generator and SHA-256 digest; raw tokens appear only in email, never
API responses or persistent delivery payloads. Type, owner, expiry and consumption
are checked independently. Verification tokens cannot reset passwords and vice
versa. The user lock serializes concurrent resends and consumers; only the current
unconsumed token can succeed. Direct writers must honor these locking conventions.

Verification defaults to 24 hours. Consumption atomically verifies the active user
and consumes outstanding verification tokens. Already verified resend requests
return the same 202 while generating no new mail. Login remains available to
unverified users. Invitation acceptance/rejection still require verified email;
future sensitive account, organization and recovery actions should explicitly
require verification/recent authentication or MFA as their policy is implemented.
No verification bypass, OAuth flow or organization privilege change is introduced.

## Password recovery

Forgot-password defaults to 15-minute tokens and issues only for active users
with an existing credential account/password hash. OAuth-only accounts, missing
addresses and inactive users receive the same 202 without tokens. Addresses use
the existing normalization helper. A replacement consumes prior outstanding reset
requests. No eligibility or SMTP failure information appears in HTTP responses.

Reset reuses the 15-character/72-byte UTF-8 password validator and configured
BCrypt encoder. Under the user lock, it validates the typed token, updates the
owned credential account, consumes all outstanding reset tokens and revokes every
session/family in one transaction. Any persistence failure rolls back all of those
changes and schedules no notification. Successful reset returns 204, does not log
the user in or issue credentials, and sends a post-commit security notification.
Old access tokens fail Identity's existing session checks immediately; refresh
cookies cannot revive revoked families. Gateway/downstream revocation remains
separate future work. No existing verification token is repurposed as a reset token.

## Public endpoints and limits

All paths below are POST /api/v1/auth/... and are explicitly permitted. Authentication
is not based on cookies, so only these public paths receive a narrow CSRF exemption;
refresh/logout Origin checks and default-deny security remain unchanged. All auth
responses are no-store. Optional Authorization headers still undergo existing
JWT validation; clients should omit stale tokens on these public recovery calls.

| Path | JSON body | Success |
| --- | --- | --- |
| verify-email | token | 204 |
| resend-verification | email | 202 generic message |
| forgot-password | email | 202 generic message |
| reset-password | token, newPassword | 204, no authentication |

Token request DTOs and password DTOs are write-only and redact diagnostic output.
Invalid, expired, consumed and cross-purpose tokens use the same sanitized 400
ProblemDetail. Invalid requests are 400; limits are 429 with Retry-After; Redis or
queue failure is generic 503. Registration keeps its existing 201 contract and
known duplicate-account behavior; this task does not claim registration enumeration
resistance.

Redis uses the existing atomic expiring Lua counters, per action and independent
normalized identifier/socket-peer IP. Token submissions hash the submitted token
for the identifier key; raw tokens/IPs/emails are never key text. X-Forwarded-For
is not trusted. Requests count regardless of account existence, avoiding eligibility
leaks through limit behavior. Redis failure/invalid results fail closed. Existing
login, refresh and invitation limits are unchanged.

## Configuration and Mailpit

The application does not load .env automatically; export settings or configure the
launch environment. No real SMTP credentials belong in Git.

| Variable | Default |
| --- | --- |
| IDENTITY_EMAIL_ENABLED | false |
| IDENTITY_FRONTEND_BASE_URL | http://localhost:3000 |
| IDENTITY_EMAIL_FROM | no-reply@opspilot.local |
| IDENTITY_SMTP_HOST / PORT | localhost / 1025 |
| IDENTITY_SMTP_USERNAME / PASSWORD | empty (external secrets) |
| IDENTITY_SMTP_AUTH / STARTTLS / SSL | true / true / false |
| IDENTITY_SMTP_CONNECTION_TIMEOUT / READ_TIMEOUT / WRITE_TIMEOUT | 5000 ms each; bounded 100–30000 |
| IDENTITY_VERIFICATION_TTL / PASSWORD_RESET_TTL | 24h / 15m |
| IDENTITY_RECOVERY_RATE_WINDOW | 15m |
| IDENTITY_REGISTRATION_EMAIL_LIMIT / REGISTRATION_IP_LIMIT | 5 / 500 |
| IDENTITY_VERIFICATION_RESEND_EMAIL_LIMIT / VERIFICATION_RESEND_IP_LIMIT | 5 / 100 |
| IDENTITY_FORGOT_PASSWORD_EMAIL_LIMIT / FORGOT_PASSWORD_IP_LIMIT | 5 / 100 |
| IDENTITY_VERIFICATION_TOKEN_LIMIT / VERIFICATION_IP_LIMIT | 10 / 100 |
| IDENTITY_PASSWORD_RESET_TOKEN_LIMIT / PASSWORD_RESET_IP_LIMIT | 10 / 100 |

Durations must be 1 second–7 days and limits positive. Existing .env.example lists
all settings. Production uses external authenticated STARTTLS (or SSL) SMTP and
an HTTPS frontend; configure the matching server port and sender address.

The developer must configure Mailpit manually. Expose SMTP on localhost:1025 and
its inbox UI on the developer-selected port (commonly 8025). For **local only**:

```sh
export SPRING_PROFILES_ACTIVE=local-dev
export IDENTITY_EMAIL_ENABLED=true
export IDENTITY_SMTP_HOST=localhost IDENTITY_SMTP_PORT=1025
export IDENTITY_SMTP_AUTH=false IDENTITY_SMTP_STARTTLS=false IDENTITY_SMTP_SSL=false
export IDENTITY_EMAIL_FROM=no-reply@opspilot.local
export IDENTITY_FRONTEND_BASE_URL=http://localhost:3000
# Also provide existing identity database, Redis and signing-key settings.
./mvnw -pl services/identity-service -am package -DskipTests
java -jar services/identity-service/target/identity-service-0.0.1-SNAPSHOT.jar
```

No Mailpit container or Compose change is performed. Production must never use
local-dev to bypass SMTP transport or cookie security requirements.

## Manual API checks

With local infrastructure and Mailpit configured, registration sends verification
mail after commit. Read tokens from the email fragment (the frontend pages do not
exist yet), not from logs or database hashes:

```sh
BASE=http://localhost:8081/api/v1/auth
curl -i "$BASE/register" -H 'Content-Type: application/json' \
  -d '{"name":"Sam","email":"sam@example.test","password":"a-long-local-test-passphrase"}'
curl -i "$BASE/resend-verification" -H 'Content-Type: application/json' \
  -d '{"email":"sam@example.test"}'
# Read only the latest verification token from Mailpit.
read -rs VERIFY_TOKEN
curl -i "$BASE/verify-email" -H 'Content-Type: application/json' \
  -d "{\"token\":\"$VERIFY_TOKEN\"}"
curl -i "$BASE/forgot-password" -H 'Content-Type: application/json' \
  -d '{"email":"sam@example.test"}'
# Read the latest reset token from Mailpit. Use a unique password outside demonstrations.
read -rs RESET_TOKEN
curl -i "$BASE/reset-password" -H 'Content-Type: application/json' \
  -d "{\"token\":\"$RESET_TOKEN\",\"newPassword\":\"another-long-local-passphrase\"}"
unset VERIFY_TOKEN RESET_TOKEN
```

Repeat token submissions to observe sanitized 400 replay rejection. Login after
reset must use the new password; pre-reset access tokens fail protected Identity
requests and old refresh cookies fail refresh. Request forgot-password for an
unknown address and compare the generic 202 body. With an OWNER/ADMIN Bearer token,
create or resend invitations using ADR 0008's endpoints, inspect Mailpit, verify
the recipient's email and POST the delivered invitation token to accept. Stop
Mailpit to simulate failure: committed registration/reset/invitations survive;
restart it and explicitly resend verification/reset/invitation mail as appropriate.

## Validation

On 2026-12-11, `./mvnw -B -ntp -pl services/identity-service -am clean verify`
passed **112 tests**, with zero failures/errors/skips: all 92 regression tests,
17 recovery integration tests and 3 SMTP configuration tests. The existing
disposable PostgreSQL/Redis fixtures and a controlled recording JavaMailSender were
used; no external SMTP server, Mailpit, paid provider or real email was required.
The executable Identity JAR packaged successfully, Hibernate schema validation
passed, and Maven resolved the Boot-managed Mail starter without version changes.

Tests cover registration verification/hash storage, MIME alternatives and escaping,
verification success/replay/expiry/concurrency, resend/replacement, generic forgot
responses, OAuth-only/inactive eligibility, password rules/hashing and concurrent
reset, token type separation, all-family revocation and old access/refresh rejection,
transaction rollback, SMTP failure after committed registration/reset/invitation,
resend recovery, verified invitation onboarding, Redis limits/failure and production
SMTP/link configuration rejection. The recording sender explicitly rejects sending
inside an active transaction. Existing authentication, persistence, organization
and invitation regression tests all remain green.

Initial sandbox access to Maven cache locks was denied; the authorized rerun with
cache/Docker access passed. Git diff/whitespace and scope checks passed. No V7,
applied-migration, Compose, frontend, gateway or unrelated-service changes occurred.
Existing non-failing Mockito/native-DNS/Tomcat shutdown messages remain. Real SMTP
transport interoperability/Mailpit and hosted CI were not executed; delivery remains
best-effort rather than durable or exactly-once.
