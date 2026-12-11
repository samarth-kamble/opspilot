# ADR 0010: Google OIDC, GitHub OAuth and explicit account linking (OP-05.6)

- Date: 2026-12-11
- Status: Accepted
- Scope: Identity Service; extends ADRs 0005–0009.

## Protocol and provider configuration

Use the Boot-managed spring-boot-starter-security-oauth2-client. Spring Security's
RestClientAuthorizationCodeTokenResponseClient sends authorization-code requests,
client_secret_post and PKCE verifiers. NimbusJwtDecoder validates Google signatures.
There is no HttpSession login mechanism, authorized-client token persistence,
provider SDK or custom token cryptography. Existing resource-server validation,
RS256 JWT issuance, session families, refresh cookies and tenant checks remain.

Google requests exactly openid/email/profile. The ID token must be RS256-signed
by the configured Google JWKS and have the expected issuer, client audience,
appropriate azp, issued/expiration times and exact per-flow nonce. Timestamp skew
is 30 seconds. A missing/false email_verified claim or malformed email is rejected.
For new users, verified email ownership is trusted only for gmail.com or a signed
hd claim matching the email domain. Other Google addresses create unverified
OpsPilot users and trigger the existing verification flow. A Workspace claim
never grants an OpsPilot organization, membership or role. This follows Google's
[authoritative email guidance](https://developers.google.com/identity/gsi/web/guides/verify-google-id-token).

GitHub requests exactly read:user and user:email. Resolve the immutable numeric
id from authenticated /user, and require exactly one primary=true, verified=true
email from authenticated /user/emails; do not trust the public profile email or
username as identity. Email assurance is used only after those checks. See
[GitHub email API](https://docs.github.com/en/rest/users/emails?apiVersion=2022-11-28)
and [authorization/PKCE documentation](https://docs.github.com/en/apps/oauth-apps/building-oauth-apps/authorizing-oauth-apps).

Both providers use S256 PKCE, including confidential web clients. Client IDs and
secrets remain in the server environment. Endpoints and callback URLs are fixed
configuration, not request-derived values. Enabled production settings require
HTTPS; HTTP is permitted only for loopback in explicit local-dev. Calls use
3-second connect/5-second read timeouts and do not follow provider HTTP redirects.
Startup does not discover providers or fetch keys. Disabled providers return 404
and require no credentials; enablement is independent.

## Browser-bound state and exchange

GET authorize creates a 32-byte random state, verifier and (Google) nonce. Redis
stores the state envelope for 300 seconds, with a hashed browser-cookie binding,
provider, operation mode and any linking user/family/deadline. Browser cookies
are HttpOnly, SameSite=Lax for cross-site provider GET callbacks, 600-second,
host-only and Secure outside local-dev. Production uses __Host-opspilot_oauth with
Path=/; local HTTP uses opspilot_oauth_browser. Refresh cookies retain their
existing Strict/HttpOnly/path/Secure policy. Never use local-dev in deployment.

An atomic Redis Lua operation compares provider/browser binding before consuming
the state. Wrong-provider/browser attempts do not consume the rightful flow.
Successful callbacks, including cancellation, consume it once. Separate fixed
callback paths plus state, token endpoint, redirect URI, PKCE and Google issuer/
nonce checks prevent mix-up. Duplicate query parameters and ambiguous code/error
callbacks fail. A supplied callback iss must match the configured provider issuer.
No caller-supplied redirect URL is honored.

Provider network calls happen without database locks. After identity resolution,
provider access, refresh and ID tokens are discarded. PKCE/nonce are removed from
the subsequent exchange payload. The callback creates a second random, single-use,
browser-bound Redis code valid for 60 seconds, and redirects only to the fixed
frontend URL with #code=<opaque code>. No OpsPilot JWT, refresh token, provider token
or reauthentication proof appears in redirects. Cancellation redirects with the
constant #oauth_error=cancelled; invalid callbacks use sanitized ProblemDetail.
Invalid proofs/grants are 400; provider transport/configuration failures are 503.

POST exchange requires the same binding cookie, exact allowed Origin, JSON and
X-OpsPilot-CSRF: 1. It consumes the exchange code before performing the operation.
Failure consumes the code: restart authentication rather than retrying/replaying
it. POST OAuth operations, including authenticated linking/unlinking, all use
these Origin/custom-header checks. GET callbacks rely on state/PKCE/browser
binding, not synchronizer CSRF tokens. CORS keeps the existing exact allowlist.
Frontend and API must be same-site for Lax/Strict cookies; arbitrary cross-site
frontend deployments are not supported by this milestone. OAuth responses are
no-store and callback redirects add Referrer-Policy: no-referrer.

Redis keys contain hashes; values include temporary verifier/identity/reauth data,
not provider tokens. Redis is a trusted security boundary requiring restricted
network access and production ACL/TLS. Initiation, callback, exchange, reauth and
unlink use the existing atomic TTL limiter pattern: defaults 30/browser and 100/
socket-peer-IP per action per five minutes. No forwarded IPs are trusted. Limits
return 429/Retry-After; Redis failures fail closed with generic 503. No automatic
provider retry or unbounded workflow is introduced.

## Account creation and identity assurance

Provider identity is (provider_id, immutable account_id): Google sub or GitHub id.
For an existing link, lock its user and re-read the account before issuing a new
session. Inactive users cannot authenticate. A provider's subsequent username,
name or email changes do not change the OpsPilot user or merge identities.

For a new identity, an existing normalized email produces 409: sign in using an
existing method and explicitly link. Never automatically link by email, even if
both providers call it verified. User, provider account and initial session are
one transaction; existing SQL uniqueness handles races and conflicts roll back
all inserts. New sessions use the shared LoginService issuer, preserve existing
session metadata/cookie rules and start without active organization context.
OAuth-created users have no credential password until a separate approved feature
adds one; password reset does not create credentials for OAuth-only accounts.

## Recent reauthentication, linking and unlinking

Password reauthentication requires an active Bearer/family and current BCrypt
credential. OAuth-only users can reauthenticate through a fresh provider round
trip, but that provider subject must already belong to the current OpsPilot user.
A new access JWT or refresh alone never counts as reauthentication. This proves
fresh control of the provider session; it does not claim that the provider forced
a new password or MFA challenge. Stronger step-up remains future policy work.

Successful reauthentication creates a 300-second one-use Redis proof bound to
browser, user and actual logical family. A link request consumes that proof and
starts a new provider flow tied to the original deadline. At completion, revalidate
active user/family and deadline, authenticate the target provider identity and
insert its account under the user lock. An identity owned by another user yields
409. Reconnecting an already-owned identity is idempotent. Linking may use a
provider email different from the user's email because both identities were
explicitly authenticated; it does not change the OpsPilot email or verification.

GET accounts lists owned id/provider/usable/createdAt metadata only. It exposes
neither hashes, provider tokens nor provider subject IDs. Unlink requires a new
reauthentication proof and the owned account UUID, and locks the user while counting
remaining usable methods. A usable credential has a valid BCrypt hash; usable
provider accounts require that provider to be enabled. Removing the last usable
method is rejected with 409. This endpoint removes provider links only; credential
removal is explicitly unsupported (400). Success revokes all user families, so
old JWTs and refresh cookies stop working immediately within Identity.

## Schema and concurrency

No V7 is needed. Existing users.email uniqueness, accounts(provider_id,account_id)
uniqueness, user locks and session tables cover the invariants. The existing
accounts_oauth_tokens_disabled constraint remains intact and all three provider
token columns remain NULL. No applied migration changes. Login/link/unlink and
password/session management coordinate on the same user-row locking convention.
Callback state and exchange codes are independently single-use in Redis; a
concurrent callback performs one token exchange, and concurrent code redemption
cannot create multiple sessions. Database conflicts are sanitized 409 responses,
not email-based merges or account transfers.

## APIs

Paths are relative to /api/v1/auth/oauth. Provider is google or github only.

| Method/path | Authentication and body | Success |
| --- | --- | --- |
| GET /{provider}/authorize | Browser, no Bearer | 302 provider redirect + binding cookie |
| GET /{provider}/callback | Provider code/state OR error/state; matching cookie | 303 fixed frontend fragment |
| POST /exchange | Bound cookie; {code}; Origin/CSRF header | 200 LoginResponse + refresh cookie, proof, or link result |
| POST /reauthenticate | Active Bearer; {password}; Origin/CSRF | 200 reauthenticationToken, expiresIn |
| POST /{provider}/reauthenticate | Active Bearer; Origin/CSRF | 200 authorizationUrl + binding cookie |
| POST /{provider}/link | Active Bearer; {reauthenticationToken}; Origin/CSRF | 200 authorizationUrl |
| GET /accounts | Active Bearer | 200 safe owned AccountView[] |
| DELETE /accounts/{id} | Active Bearer; {reauthenticationToken}; Origin/CSRF | 204; all sessions revoked |

Login exchange returns the existing accessToken/tokenType/expiresIn/user contract.
Provider reauthentication exchange returns the proof contract. Linking exchange
returns {status:"linked",accountId,provider}. Errors use existing ProblemDetail
handling: 400 invalid/expired/replayed flow, 401 inactive login, 403 reauth/origin
failure, 404 disabled provider/foreign account, 409 merge/ownership/last-method
conflict, 429 limit and 503 Redis/provider failure. No default OAuth login page,
form login, Basic authentication, gateway route or frontend screen is added.

## Provider setup and manual testing

Register a Google **Web application** OAuth client, consent screen/test users and
exact redirect URI:

- http://localhost:8081/api/v1/auth/oauth/google/callback

Register a GitHub **OAuth App**, set its homepage to the trusted frontend and exact
callback:

- http://localhost:8081/api/v1/auth/oauth/github/callback

For deployed applications register the exact HTTPS backend equivalents; do not
allow wildcard/dynamic callbacks. Keep secrets outside Git. Configuration:

| Environment variable | Default/purpose |
| --- | --- |
| IDENTITY_GOOGLE_ENABLED | false |
| IDENTITY_GOOGLE_CLIENT_ID / IDENTITY_GOOGLE_CLIENT_SECRET | empty, external credentials |
| IDENTITY_GOOGLE_CALLBACK_URL | exact Google callback above |
| IDENTITY_GITHUB_ENABLED | false |
| IDENTITY_GITHUB_CLIENT_ID / IDENTITY_GITHUB_CLIENT_SECRET | empty, external credentials |
| IDENTITY_GITHUB_CALLBACK_URL | exact GitHub callback above |
| IDENTITY_OAUTH_FRONTEND_URL | http://localhost:3000/oauth/callback |
| IDENTITY_OAUTH_STATE_SECONDS | 300 (30–600) |
| IDENTITY_OAUTH_EXCHANGE_SECONDS | 60 (10–120) |
| IDENTITY_OAUTH_REAUTH_SECONDS | 300 (30–300) |
| IDENTITY_OAUTH_BROWSER_LIMIT / IDENTITY_OAUTH_IP_LIMIT | 30 / 100 |

Restart Identity with selected providers enabled, external credentials, Redis and
existing database/JWT settings. For local HTTP use explicit local-dev. Ensure
IDENTITY_AUTH_ALLOWED_ORIGINS contains the exact trusted frontend origin; the
frontend URL setting does not silently broaden that allowlist.

1. With the existing frontend dev origin served at localhost:3000 (no OAuth UI is
   implemented), navigate the browser to localhost:8081/api/v1/auth/oauth/google/authorize
   or the corresponding github URL. Complete real provider consent.
2. The provider callback redirects to the fixed frontend path with #code=... . A
   served 404 page can retain that fragment; from the same trusted browser origin,
   redeem it with credentials included. For example, in DevTools:

```javascript
const code = new URLSearchParams(location.hash.slice(1)).get('code');
history.replaceState(null, '', location.pathname);
const result = await fetch('http://localhost:8081/api/v1/auth/oauth/exchange', {
  method: 'POST', credentials: 'include',
  headers: {'Content-Type': 'application/json', 'X-OpsPilot-CSRF': '1'},
  body: JSON.stringify({code})
}).then(r => r.json());
```

3. Login returns the OpsPilot JWT in JSON and sets an HttpOnly refresh cookie.
   Repeated logins with the same provider subject must resolve the same user.
   Attempt a matching-email different provider identity and expect 409, not merging.
4. For linking, first log in to the intended OpsPilot user. Reauthenticate with its
   password or an already-linked provider, then POST link using the one-use proof,
   complete provider authentication and exchange in the same browser.
5. List accounts, obtain a fresh proof and unlink a provider. Verify last-method
   protection and that successful unlink revokes previous access/refresh sessions.
6. Test cancellation and restart a fresh flow. Do not replay callbacks or exchange
   codes; no raw provider/OpsPilot tokens belong in URLs, logs or screenshots.

The existing single Postman collection has a guarded browser/manual OAuth folder
and all eight new endpoint contracts. runOAuth defaults false; unlink also requires
runDestructive=true. Postman/browser cookie jars are separate: transferring an
HttpOnly binding cookie through DevTools into Postman's localhost jar is a local
manual testing option, never a production workflow or exportable secret. Ordinary
provider callbacks already run in the browser; do not resend them from Postman.

## Validation and limits

On 2026-12-11, `./mvnw -B -ntp -pl services/identity-service -am clean verify`
passed **135 tests** with zero failures/errors/skips: all 112 regressions, 20 OAuth
integration tests and three OAuth configuration tests. Existing disposable
PostgreSQL/Redis fixtures were reused. A local HTTP provider enforced PKCE verifier,
client credentials and redirect URI, served signed RSA Google ID tokens/JWKS and
authenticated GitHub user/email endpoints. No real OAuth credentials or remote
provider calls were required. The executable Identity JAR packaged successfully.

Coverage includes Google/GitHub creation and existing-account login, assured vs
unverified Google email, GitHub verified-primary selection, nonce/signature/issuer/
audience/expiry rejection, wrong/missing provider emails, PKCE failure, invalid/
expired/replayed and wrong-browser/provider state, single-use exchange and concurrent
callbacks, inactive users, no email merging, password/provider reauth, cross-user
link/unlink rejection, proof expiry, last-method protection, rollback, cancellation,
provider failure, Origin enforcement and Redis outage/rate limits. A failing first
run revealed Spring's wrapped provider-outage error being classified as 400; that
case now maps to 503 while invalid grants remain 400. The final full run passed.

The Postman v2.1 schema, script syntax, endpoint coverage, Git diff/whitespace and
scope checks were reviewed. No migration, frontend/gateway or infrastructure
changes occurred. Existing non-failing Mockito/native-DNS/Tomcat shutdown messages
remain. Real Google/GitHub consent, MFA prompts, production TLS, hosted CI and the
Postman browser runner were not exercised. Configure real clients and execute the
manual procedure before asserting provider interoperability.
