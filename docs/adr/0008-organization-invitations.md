# ADR 0008: Invitation-based organization onboarding (OP-05.5A)

- Date: 2026-12-10
- Status: Accepted
- Extends ADR 0007. Applies only to Identity Service.

## Trust and authorization

Every endpoint requires an active authenticated user and an active, unrevoked
logical session, with the existing JWT signature/issuer/audience/expiry/context
checks. Organization management uses current path-specific database memberships,
not client roles or tenant claims. OWNER may invite ADMIN, ENGINEER and VIEWER;
ADMIN may invite/manage only ENGINEER and VIEWER invitations. ENGINEER/VIEWER cannot
list, create, resend or revoke invitations. ADMIN listings omit ADMIN invitations.
Foreign organizations and invitation IDs return 404 without exposing tenant data.

Creation rejects existing organization members and duplicate pending invitations.
Resend checks both the acting administrator's permissions and the **original**
inviter's current active-user membership/role. Resend does not adopt the actor as
inviter. Acceptance checks the original inviter again; a removed, inactive or
insufficiently privileged inviter cannot confer stale authority. Owners may revoke
such invitations and issue new ones. No invitation can grant OWNER: ownership
transfer remains the sole API for granting that role.

Acceptance and rejection both require verified ownership of the authenticated
user's normalized email, matching the invitation. Registration and possession of a
JWT with that email are not proof. Verification status is read from the locked
user row, not trusted from JWTs. OP-05.5B will implement delivery/verification;
this milestone uses verified-user **test fixtures only**, with no public bypass.
Inactive recipients cannot act. Successful acceptance returns membership metadata
and does not switch the user's active organization or issue tokens.

## V6 schema and lifecycle

V6 adds only invitations: UUID ID and organization/inviter foreign keys; normalized
email; ADMIN/ENGINEER/VIEWER role; unique SHA-256 token_hash; PENDING/ACCEPTED/
REJECTED/REVOKED/EXPIRED status; expiration, acceptance and UTC creation/update
timestamps. Check constraints enforce normalized nonempty email, allowed roles and
statuses, a 64-character lowercase SHA-256 digest, acceptance timestamp consistency
and an expiration after creation. The existing update timestamp trigger is reused.
Indexes support organization pagination, inviter references and pending expiration.
No applied migration, session schema, existing database or volume is reset.

A partial unique index on (organization_id, email) WHERE status='PENDING' prevents
concurrent pending duplicates even for non-API writers. A wall-clock-dependent
partial predicate is not used. Under the organization lock, creation/resend first
mark expired pending rows for that email EXPIRED, freeing the slot. Thus expired
rows do not permanently block new invitations. Read-only listings compute the
effective EXPIRED status from the deadline without a background job. Attempting
to consume/revoke an expired pending invitation persists its EXPIRED transition
and returns 400. Terminal invitations return 409 when consumed again.

Resend supports PENDING and EXPIRED invitations, resets the expiration from now
and replaces the token hash on the same row. It cannot resurrect ACCEPTED,
REJECTED or REVOKED invitations, nor supersede a newer pending invitation for the
same email. Old resend tokens become invalid immediately on commit. Revocation is
idempotent for an already REVOKED invitation. Rejection consumes a pending token;
both rejection and revocation permit a later fresh invitation.

## Token security, delivery and transactions

The existing OpaqueTokens generator supplies 32 cryptographically random bytes
(256 bits), encoded as a 43-character Base64URL token. Only its SHA-256 hex digest
is stored. Public create/list/resend/accept responses contain neither raw tokens
nor hashes. Token request DTOs are write-only and redact diagnostic output.
Requests and delivery arguments must never be logged. No custom cryptography or
additional dependencies are introduced.

InvitationDelivery is a narrow trusted interface receiving the recipient,
organization display name, invitation ID, raw token and expiry. The default
production adapter deliberately returns 503: real email delivery is not configured.
It does not log tokens, discard them while claiming success, or expose a development
token endpoint. Integration tests install an in-memory capturing adapter. Therefore
normal production create/resend attempts roll back until a real adapter exists;
201/200 behavior is exercised through the test adapter. There is no SMTP integration.

For this milestone delivery is synchronous inside the transaction after flushing
the invitation. The default adapter fails before external effects, and its failure
rolls back creation or token replacement. A future real email adapter must address
commit-aware delivery, retries, deduplication and secure secret handling; this
interface does **not** make database commits and external delivery atomic. No
production delivery reliability or outbox behavior is claimed here.

All invitation mutations serialize on the existing organization row lock, shared
with organization, membership and ownership changes. Token consumption acquires
user → organization locks, reads only a scalar organization ID before waiting,
then reloads the token entity. Resend/accept cannot both succeed with a token that
resend has invalidated; concurrent acceptance creates one membership and consumes
the invitation once. Membership insertion and ACCEPTED/accepted_at are one
transaction, backed by the existing membership unique constraint. Unexpected
persistence failures roll back both. Only a deliberate InvitationExpiredException
commits an expiry transition while returning an error; other failures roll back.
Ordinary organization mutations acquire no user lock after their organization lock.

## Abuse protection and configuration

Authorized creation and resend share an atomic Redis fixed-window limiter using
the existing Lua implementation. Independent counters apply per authenticated user
(across organizations) and per organization (across administrators). Default limits:
20/user and 100/organization per hour. Keys hash identifiers and have TTLs; blocked
attempts do not extend the window. Permission checks precede charging, while validly
authorized duplicate/failing attempts count. No forwarded IP headers are trusted.

Exceeded limits return 429 with Retry-After. Redis failures or invalid limiter
results return 503/Retry-After 5 without writes or delivery; protection never
silently bypasses Redis. Rate limiting remains separate from future gateway limits.

| Environment variable | Default |
| --- | --- |
| IDENTITY_INVITATION_TTL | 48h |
| IDENTITY_INVITATION_USER_LIMIT | 20 |
| IDENTITY_INVITATION_ORGANIZATION_LIMIT | 100 |
| IDENTITY_INVITATION_RATE_WINDOW | 1h |

TTL is bounded to 1 second–30 days; rate windows to 1 second–1 day; limits must be
positive. Defaults and examples are in application.yml and .env.example.

## API contracts

All operations authenticate exclusively via Bearer headers, not cookies. Explicit
route permissions and narrow CSRF exemptions preserve default-deny security; cookie
refresh/logout retain their Origin/custom-header protections. CORS uses the existing
allowed origins. All invitation responses, including failures, are no-store.
ProblemDetail is reused: 400 invalid input/token/expiration; 401 invalid/inactive
session; 403 permissions, email verification or mismatch; 404 inaccessible resource;
409 duplicate/terminal invitation or existing membership; 429 limits; 503 Redis or
delivery unavailable. Unexpected failures are sanitized 500 responses.

Paths are relative to /api/v1:

| Endpoint | Request | Success |
| --- | --- | --- |
| POST /organizations/{id}/invitations | email, role | 201 InvitationResponse + Location |
| GET /organizations/{id}/invitations?page=0&size=20 | — | 200 items, page, size, hasNext |
| POST /organizations/{id}/invitations/{invitationId}/resend | — | 200 InvitationResponse |
| DELETE /organizations/{id}/invitations/{invitationId} | — | 204 |
| POST /invitations/accept | token | 200 organizationId, membershipId, role |
| POST /invitations/reject | token | 204 |

Pagination is bounded to size 1–100 and page 0–1,000,000, ordered by createdAt and
ID descending. Slice queries avoid an unnecessary total-count query. Listing
contains invitation metadata only: id, organizationId, inviterId, email, role,
status, expiresAt, acceptedAt, createdAt and updatedAt.

Example creation body:

```json
{"email":"engineer@example.com","role":"ENGINEER"}
```

Example metadata response (illustrative UUIDs/timestamps):

```json
{"id":"11111111-1111-4111-8111-111111111111","organizationId":"22222222-2222-4222-8222-222222222222","inviterId":"33333333-3333-4333-8333-333333333333","email":"engineer@example.com","role":"ENGINEER","status":"PENDING","expiresAt":"2026-12-12T12:00:00Z","acceptedAt":null,"createdAt":"2026-12-10T12:00:00Z","updatedAt":"2026-12-10T12:00:00Z"}
```

Acceptance/rejection body: `{"token":"<43-character opaque token from trusted delivery>"}`.
Acceptance response: `{"organizationId":"<UUID>","membershipId":"<UUID>","role":"ENGINEER"}`.

For manual authenticated metadata checks:

```sh
BASE=http://localhost:8081/api/v1
ORG_ID='<owned organization UUID>'
read -rs ACCESS_TOKEN
curl -i "$BASE/organizations/$ORG_ID/invitations?page=0&size=20" \
  -H "Authorization: Bearer $ACCESS_TOKEN"
curl -i -X POST "$BASE/organizations/$ORG_ID/invitations" \
  -H "Authorization: Bearer $ACCESS_TOKEN" -H 'Content-Type: application/json' \
  -d '{"email":"engineer@example.com","role":"ENGINEER"}'
# Creation currently returns 503 with the default unavailable delivery adapter.
unset ACCESS_TOKEN
```

End-to-end acceptance through public development APIs remains blocked until
verified-email delivery and a real invitation adapter exist. Do not alter database
verification flags or expose tokens as a production workaround. Tests use isolated
verified fixtures and in-memory delivery to exercise the complete lifecycle.

## Validation

On 2026-12-10, `./mvnw -B -ntp -pl services/identity-service -am clean verify`
passed **92 tests**, with zero failures/errors/skips: all 67 regressions, 24 new
invitation integration tests and one default-delivery test. V6 migration, Hibernate
schema compatibility, HTTP startup/health regressions and executable JAR packaging
passed using the existing disposable PostgreSQL 17 and Redis 8 fixtures.

Coverage includes role restrictions, cross-tenant IDs, current inviter authority,
normalized email, existing members, duplicate/concurrent creation, secure generation
and hash-only persistence, effective expiration and replacement, committed EXPIRED
state, resend invalidation, verified-email acceptance and mismatch rejection,
concurrent acceptance/resend, rejection/revocation, atomic acceptance rollback,
delivery-failure rollback, inactive users/organizations, bounded pagination,
partial-index/check/FK constraints and Redis limits/TTL/fail-closed behavior.

The sandbox initially prevented Maven cache lock access; the authorized rerun with
cache/Docker access passed the full lifecycle. The persistence test's expected
migration version was updated from V5 to V6. Existing Mockito agent, native-DNS
fallback and Tomcat shutdown messages remain non-failing. Git diff/whitespace and
scope checks passed. No dependency/version, previously applied migration, unrelated
service or persistent development database/volume changed. Hosted CI, SMTP and
real email delivery were not exercised.
