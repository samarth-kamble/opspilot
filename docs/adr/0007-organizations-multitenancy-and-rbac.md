# ADR 0007: Organizations, session tenant context and RBAC (OP-05.5)

- Date: 2026-12-10
- Status: Accepted
- Extends ADRs 0004–0006. Applies to Identity Service only.

## Authorization and tenant boundaries

Organization resources require a cryptographically valid Bearer JWT, an active
user and an unexpired, unrevoked logical session. Authorization uses database
memberships for the requested organization on every operation. Client-supplied
roles and tenant IDs are never authority. Inaccessible, inactive and nonexistent
organizations all return 404. Authorized members lacking an administrative
permission receive 403. Invalid requests receive 400, missing/invalid/stale
credentials 401, and uniqueness/ownership conflicts 409, using ProblemDetail.

Identity organization administration is account-scoped: a user can list or select
any of their organizations without already selecting one. Path-specific membership
controls operations even when a different organization is selected. Being OWNER
in A grants no permissions in B. All members can read their organization and its
membership directory (including members' names and emails); membership identifiers
are membership UUIDs, not user UUIDs. No public member-add API exists.

| Operation | OWNER | ADMIN | ENGINEER | VIEWER |
| --- | --- | --- | --- | --- |
| Create organization; list own organizations; activate own membership | Yes | Yes | Yes | Yes |
| Read organization and member directory | Yes | Yes | Yes | Yes |
| Update organization details | Yes | Yes | No | No |
| Change/remove ENGINEER or VIEWER | Yes | Yes, only grant ENGINEER/VIEWER | No | No |
| Change/remove ADMIN | Yes | No | No | No |
| Demote/remove OWNER | Only if another OWNER remains | No | No | No |
| Grant OWNER | Ownership transfer only | No | No | No |
| Transfer ownership; deactivate organization | Yes | No | No | No |

Creation does not require prior membership: every active authenticated user may
create an organization and becomes its OWNER. The first row of the matrix describes
account-level capabilities, not privileges granted by an existing organization.
Future service/incident reads and recovery operations must define their own
ENGINEER/VIEWER/administrative permission policy; none is implemented here.

## Transactions, ownership and concurrency

Organization creation and initial OWNER membership are one transaction. Slugs are
stripped, lowercased with Locale.ROOT and limited to lowercase kebab characters.
V5 adds only a unique index on lower(slug), protecting concurrent and non-API
writers. Existing case-sensitive uniqueness is retained. Inactive slugs remain
reserved. Previously applied migrations are unchanged. If existing data contains
case-colliding slugs, V5 fails safely; an operator must resolve that data explicitly
before applying it. No automatic renames, resets or volume changes are performed.

All organization mutations acquire a pessimistic lock on the organization row
before reading memberships. Permission checks, owner counting, changes and commit
are serialized per organization. Removing or demoting the last OWNER returns 409.
PATCH cannot grant OWNER. Ownership transfer requires another existing member
whose user is active, promotes that member to OWNER and demotes the caller to
ADMIN atomically. Other preexisting OWNERs are preserved. Concurrent transfers
must recheck the caller's current role after acquiring the lock.

Membership rows have no active flag: an existing membership in an active
organization is usable by an active user. Removing a membership clears that
user's active_organization_id on **all** current and historical session rows before
deleting it, preserving the existing composite foreign key. Deactivation clears
all session references to the organization and sets is_active=false, retaining
memberships and organization history. Neither operation deletes session history
or logs the user out of unrelated organizations.

Session operations retain user-row locking. Activation and refresh acquire locks
in user → organization → session order. Ordinary organization mutations acquire
organization → session locks and never acquire a user lock afterwards. Refresh
resolves membership before writing session rows and explicitly overwrites any
cached organization reference with the validated value, including null after
removal. This avoids restoring a foreign key cleared while refresh waited.

## Active organization and JWTs

Activation updates only the current refresh row for the authenticated family and
returns a new RS256 access token with org_id and role from the database. It does
not rotate the refresh cookie, change family identity or extend absolute expiry.
New login remains unscoped. Refresh validates the current organization and
membership under the organization lock, uses its current role, and drops both
claims if the context is no longer valid. Signing/persistence failures roll back
activation or refresh. Existing strict refresh reuse detection remains unchanged.

JWT decoding requires org_id/role to be absent together or a valid UUID/known-role
pair. After decoding, Identity's session filter compares both claims with current
session context and database state. Old unscoped or different-organization tokens
fail after switching; role changes, membership removal and deactivation invalidate
outdated scoped tokens. Refresh can recover a current token using the existing
cookie protections. Tokens with exactly the current context remain usable until
normal expiry/revocation; this is not a per-jti blacklist. Organization mutations
also recheck database permissions under their lock. Requests already authorized
before a concurrent commit are not retroactively cancelled.

A future gateway and downstream service must validate signature, issuer, audience,
expiry and session revocation, verify active tenant/membership/role state, and
scope every resource query to the authorized tenant. Offline JWT validation alone
cannot provide immediate enforcement of these changes. No gateway routes,
distributed authorization cache or downstream implementation are added.

## HTTP security and input contracts

Organization operations authenticate only via explicit Bearer headers; refresh
cookies cannot authenticate them. Their paths are excluded from synchronizer-token
CSRF checks for that reason. Cookie-authenticated refresh/logout retain mandatory
allowed Origin, X-OpsPilot-CSRF: 1, JSON and existing SameSite/HttpOnly/Secure rules.
CORS permits PATCH for configured origins. Organization responses, including
activation, are no-store. Default-deny protection remains for unimplemented APIs.

Names are stripped and bounded to 150 characters; slugs to 100; optional logos
to 2048 characters and HTTP(S) URLs (no fetching is performed). Metadata accepts
JSON objects with at most four nesting levels, 32 entries per object/list, 256
visited values and 8192 bytes of scalar/key text; strings are bounded to 1024
characters and keys to 64. This is auxiliary untrusted data, never authorization.
PATCH null/omitted fields leave values unchanged; an empty logo clears it and an
empty metadata object replaces its contents. Empty patches are rejected.

## APIs and examples

All paths below are relative to http://localhost:8081/api/v1.

| Method/path | Request | Successful response |
| --- | --- | --- |
| POST /organizations | name, slug, optional logo and metadata | 201 OrganizationResponse + Location |
| GET /organizations | — | 200 OrganizationResponse[] (own active organizations) |
| GET /organizations/{id} | — | 200 OrganizationResponse |
| PATCH /organizations/{id} | Any supported organization fields | 200 OrganizationResponse |
| DELETE /organizations/{id} | — | 204 |
| POST /organizations/{id}/activate | — | 200 accessToken, tokenType, expiresIn, user |
| GET /organizations/{id}/members | — | 200 MemberResponse[] |
| PATCH /organizations/{id}/members/{memberId} | role | 200 MemberResponse |
| DELETE /organizations/{id}/members/{memberId} | — | 204 |
| POST /organizations/{id}/transfer-ownership | memberId | 204 |

Creation example:

```json
{"name":"Platform Team","slug":"platform-team","logo":"https://example.com/logo.svg","metadata":{"region":"eu"}}
```

OrganizationResponse contains id, name, slug, logo, metadata, the caller's current
role, createdAt and updatedAt. MemberResponse contains membership id, userId,
name, email, role and active (user status). Neither contains credentials or token
hashes. Activation uses the existing login response, for example:

```json
{"accessToken":"<JWT with org_id and role>","tokenType":"Bearer","expiresIn":900,"user":{"id":"<user UUID>","name":"Sam","email":"sam@example.com","emailVerified":false}}
```

expiresIn is capped by the remaining absolute session lifetime. No refresh token
is present in the body or a new cookie on activation.

Manual commands (supply a valid login access token; retain the login cookie jar):

```sh
BASE=http://localhost:8081/api/v1
# Enter the login token without placing its literal value in shell history.
read -rs ACCESS_TOKEN
curl -i "$BASE/organizations" -H "Authorization: Bearer $ACCESS_TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"name":"Platform Team","slug":"platform-team"}'
ORG_ID='<created organization UUID>'
curl -i "$BASE/organizations" -H "Authorization: Bearer $ACCESS_TOKEN"
curl -i "$BASE/organizations/$ORG_ID" -H "Authorization: Bearer $ACCESS_TOKEN"
curl -i -X PATCH "$BASE/organizations/$ORG_ID" -H "Authorization: Bearer $ACCESS_TOKEN" \
  -H 'Content-Type: application/json' -d '{"name":"Platform Engineering"}'
curl -i -X POST "$BASE/organizations/$ORG_ID/activate" -H "Authorization: Bearer $ACCESS_TOKEN"
# Replace ACCESS_TOKEN with the returned token: the old context is now stale.
read -rs ACCESS_TOKEN
curl -i "$BASE/organizations/$ORG_ID/members" -H "Authorization: Bearer $ACCESS_TOKEN"
MEMBER_ID='<existing member membership UUID>'
curl -i -X PATCH "$BASE/organizations/$ORG_ID/members/$MEMBER_ID" \
  -H "Authorization: Bearer $ACCESS_TOKEN" -H 'Content-Type: application/json' -d '{"role":"ENGINEER"}'
curl -i -X POST "$BASE/organizations/$ORG_ID/transfer-ownership" \
  -H "Authorization: Bearer $ACCESS_TOKEN" -H 'Content-Type: application/json' \
  -d "{\"memberId\":\"$MEMBER_ID\"}"
# Refresh obtains updated claims after role/context changes. Use the configured allowed Origin.
curl -i -b /tmp/opspilot.cookies -c /tmp/opspilot.cookies -X POST "$BASE/auth/refresh" \
  -H 'Origin: http://localhost:3000' -H 'X-OpsPilot-CSRF: 1' -H 'Content-Type: application/json'
# As a current OWNER/authorized administrator, use fresh credentials for destructive membership operations:
curl -i -X DELETE "$BASE/organizations/$ORG_ID/members/$MEMBER_ID" -H "Authorization: Bearer $ACCESS_TOKEN"
curl -i -X DELETE "$BASE/organizations/$ORG_ID" -H "Authorization: Bearer $ACCESS_TOKEN"
unset ACCESS_TOKEN
```

Secure cookies require HTTPS or the explicit existing local-development cookie
configuration; see ADR 0006. Membership fixtures are seeded only in disposable
tests. There is no production invitation/member-add flow yet, so transfer cannot
be demonstrated to a second member through public APIs alone. After transfer,
the old owner's scoped token must be refreshed and only the new owner may deactivate.
Future frontend code must single-flight refresh requests (strict replay detection)
and replace access tokens after switching or membership/role changes.

## Validation

On 2026-12-10, `./mvnw -B -ntp -pl services/identity-service -am clean verify`
passed **67 tests**, with zero failures/errors/skips, and packaged the executable
Identity Service JAR. This includes all 47 prior tests and 20 new organization
integration tests using the existing disposable PostgreSQL 17/Redis fixtures and
ephemeral RSA keys. Flyway V5 and Hibernate schema validation passed.

Coverage includes creation/OWNER atomicity, insertion and transfer rollback,
normalization and concurrent slug conflicts, isolated listing/resources, all role
permissions, privilege-escalation rejection, cross-tenant member IDs, last-owner
protection, active-target transfer and concurrent ownership changes, stable session
identity/expiry, switching, stale and malformed tenant claims, role-aware refresh,
membership-history cleanup, deactivation and signing-failure rollback. A latch
forces refresh to cache its old session before membership removal commits, proving
that subsequent refresh drops context without restoring the composite foreign key.

Initial verification exposed the persistence test's old V4 expectation; it now
expects V5. During test development, the added concurrency hook required stubbing
the concrete service behind its transaction proxy rather than an abstract Spring
Data repository; an import shadowing error in that test was also corrected. The
final full lifecycle passed. Git diff/whitespace and changed-file scope checks
passed. No dependencies or selected versions changed. No previously applied
migration or provisioning script changed; no persistent development data was touched.

Existing non-failing Mockito dynamic-agent, Netty native-DNS fallback and Tomcat
socket-close messages appear during tests. Hosted CI, gateway enforcement and
production deployment were not exercised. OAuth, verification delivery,
invitations/member onboarding, downstream tenant enforcement and history retention
remain separate work.
