# ADR 0005: Login, RS256 access tokens and Redis abuse protection (OP-05.3)

- Date: 2026-12-10
- Status: Accepted
- Extends ADRs 0003/0004; supersedes their statements that login/JWT/Redis are unimplemented.

## Login contract and credential verification

`POST /api/v1/auth/login` accepts JSON email/password. Success returns 200 with
`accessToken`, `tokenType: Bearer`, `expiresIn: 900` by default and `user` containing
only id/name/email/emailVerified. The opaque refresh token appears only in the
HttpOnly cookie. Authentication responses, including errors and registration,
carry `Cache-Control: no-store`. Malformed fields return sanitized 400
ProblemDetail; invalid credentials return the same generic 401 regardless of
unknown user, wrong password, missing credential account or inactive user.

Use existing email normalization and BCrypt PasswordEncoder. Login passwords are
not stripped or normalized and are not subjected to registration's minimum-length
policy. DTO length is bounded; malformed/over-72-byte UTF-8 passwords cannot cause
BCrypt truncation or a successful login. Every well-formed attempt reaching
credential verification does one BCrypt matches operation, using a startup-created
dummy hash at the configured cost for unknown/missing/malformed credential hashes.
Inactive-user rejection occurs after verification. This mitigates enumeration; it
is not a claim of constant wall-clock timing across database states or hash costs.
The credential account must reference the user and use their UUID as account_id.

Unverified email is deliberately allowed during this development milestone because
verification delivery is not implemented. This must be revisited before production.
No default Spring user/password is generated and no interactive login mechanism,
OAuth flow, role claims, organization creation or gateway routing is added.

## Asymmetric access tokens and key management

Use the existing Boot-managed security OAuth2 resource-server starter and its
Spring Security/Nimbus JWT support. No JWT library version overrides or custom
signing implementation are introduced. Keys are RSA PEM files configured through
IDENTITY_JWT_PRIVATE_KEY (PKCS#8) and IDENTITY_JWT_PUBLIC_KEY (X.509/SPKI), using
Spring Resource locations such as `file:./credentials/identity/private.pem`.
Missing, mismatched or undersized (<2048-bit) keys fail startup. Production never
generates signing keys. The explicit developer script generates 3072-bit PEMs
under a restrictive umask, refuses overwrite and serializes concurrent generation.
Private files are 0600; credentials/ and PEM files are already gitignored.

JWTs use RS256 and a stable `kid` derived by Nimbus from the RSA public JWK's
RFC 7638 thumbprint. `GET /.well-known/jwks.json` exposes only public parameters.
The active key is stable across restarts when the external PEM files are retained.
Only one active key is published now. Replacing it invalidates old access tokens;
coordinated overlapping-key rotation is not implemented.

Claims are sub (user UUID), iss, aud, iat, exp, jti (unique UUID) and sid (session
UUID). There is no name, email, password, raw refresh token, organization or role.
Default access lifetime is 15 minutes; response expiresIn follows the configured
whole-second lifetime. The decoder pins RS256 and validates the signature, issuer,
audience, required UUID claims, issued-at/expiry consistency and timestamps, with
30 seconds of clock skew. Resource-server validation is wired into the filter
chain; valid tokens still confer no access to unimplemented endpoints.
See [Spring Security JWT validation](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html).

## Initial sessions and cookies

After credential verification, generate 32 cryptographically random bytes using
JDK SecureRandom and URL-safe base64 encoding. Store only the standard SHA-256
hex digest in sessions.token_hash, never the raw refresh token. This is a
high-entropy token digest, not a password hashing replacement. JPA generates the
session UUID and a separate UUID starts its family. Session expiry defaults to
seven days. active_organization_id and revoked_at remain null. Session persistence
and access-token signing complete in one transaction: signing/database failure
cannot leave a committed partial session.

Capture only the socket peer address; set server.forward-headers-strategy=none.
Do not trust Forwarded or X-Forwarded-For supplied by clients. User-Agent is bounded
to 512 Unicode code points. Do not log credentials, token/hash values, private keys
or diagnostic DTOs containing them. SQL/bind/row-detail logging remains disabled.

Cookie: `opspilot_refresh`, HttpOnly, SameSite=Strict, host-only (no Domain),
Path=/api/v1/auth, Max-Age equal to the refresh lifetime. Secure is on by default
and for all profiles except an explicitly selected `local-dev` profile. Do not
enable local-dev in a deployed environment. No refresh/rotation/logout endpoint
exists, so the cookie cannot yet be exchanged or revoked through an API.
Stateless bearer validation does not check session revocation on every request.

The chain allows POST registration/login and GET JWKS/health/liveness/readiness,
with default deny for everything else. Invalid bearer tokens return sanitized 401;
requests denied by endpoint policy return 403. Form login, Basic, servlet sessions
and logout remain disabled. Registration/login do not authenticate through existing
cookies and have narrow CSRF exemptions. CSRF protection remains enabled elsewhere
and must be integrated when cookie-authenticated operations are implemented.

## Redis login rate limits

Use the Boot-managed Redis starter against existing standalone Redis. Defaults:
10 attempts per normalized email and 100 per trusted socket IP, in independent
15-minute fixed windows. All attempts count, including successful ones. These are
configurable, authentication-specific limits, separate from future gateway limits.
Keys contain SHA-256 account/IP digests, not plaintext identifiers; hashes are
still sensitive pseudonymous data and must not be logged.

One Lua operation increments both counters and sets/repairs TTLs atomically.
Blocked attempts do not extend the windows. Expiration restores access without
permanent lockout. The response is 429 ProblemDetail with Retry-After rounded up
from the longest exceeded window. Limits are charged before BCrypt work and any
session insert. Existing application data is never changed by the limiter.
See [Redis atomic counters](https://redis.io/docs/latest/commands/incr/).

Redis errors, connection failures, missing script results or invalid TTL results
fail closed with 503 ProblemDetail and Retry-After: 5. No session/cookie/token is
issued on that path. Connection and command timeouts are one second. Redis outage
also affects aggregate health; liveness/readiness probe behavior remains separate.
Counters are not durable lockouts and can be lost during Redis restart/eviction.
The current two-key script targets standalone Redis; a future Redis Cluster design
must address cross-slot atomicity before deployment. No bypass/fallback limiter is
introduced. Broader bot defense and registration rate limiting remain future work.

## Local configuration and commands

Required alongside OP-05.1 database credentials:

- IDENTITY_JWT_PRIVATE_KEY / IDENTITY_JWT_PUBLIC_KEY: external PEM Resource locations.
- REDIS_HOST / REDIS_PORT (defaults localhost/6379), optional REDIS_PASSWORD.
- IDENTITY_JWT_ISSUER / IDENTITY_JWT_AUDIENCE (defaults http://localhost:8081 / opspilot-api).
- Optional IDENTITY_ACCESS_TOKEN_TTL=15m, IDENTITY_REFRESH_TOKEN_TTL=7d.
- Optional IDENTITY_LOGIN_ACCOUNT_LIMIT=10, IDENTITY_LOGIN_IP_LIMIT=100,
  IDENTITY_LOGIN_RATE_WINDOW=15m and existing IDENTITY_BCRYPT_STRENGTH=12.

`.env.example` lists these values. Export the ignored .env as in ADR 0003. From the
repository root, generate keys explicitly once before starting the service:

```sh
sh infrastructure/scripts/generate-identity-keys.sh
set -a
. ./.env
set +a
# Only for explicit localhost HTTP development:
export SPRING_PROFILES_ACTIVE=local-dev
java -jar services/identity-service/target/identity-service-0.0.1-SNAPSHOT.jar
```

The existing PostgreSQL and Redis must be reachable; these commands do not start
or recreate infrastructure. Register a disposable development account as in
ADR 0004, then test login (use the same example password only for that test account):

```sh
umask 077
curl -i -c /tmp/opspilot-login-cookies.txt \
  http://localhost:8081/api/v1/auth/login \
  -H 'Content-Type: application/json' --data-binary @- <<'JSON'
{"email":"test-user@example.com","password":"Example-only-passphrase-123!"}
JSON
curl --fail http://localhost:8081/.well-known/jwks.json
```

The cookie jar and access token are credentials; keep them private. Expect 200,
Bearer, expiresIn 900, four public user fields and an HttpOnly cookie (Secure absent
only with local-dev). Invalid credentials produce generic 401. Exceeding either
limit produces 429/Retry-After. Redis unavailability produces 503, never bypass.
The resulting refresh cookie is deliberately unused until the next milestone.

## Verified results

On 2026-12-10, `./mvnw -B -ntp -pl services/identity-service -am clean verify`
completed successfully: 31 tests, zero failures/errors/skips, executable JAR built.
This includes the original 18 tests, 8 login integration tests, 4 authentication
utility tests and 1 Redis connection-failure test. PostgreSQL and Redis were
isolated Testcontainers; RSA keys were ephemeral test-only files, not development
or deployed signing keys. Persistent infrastructure/data were not modified.

Coverage includes successful unverified-email login, normalized identifiers,
BCrypt work for unknown/inactive/missing-credential cases, generic errors, JWT
claims/RS256/signature/issuer/audience/expiry validation, session persistence and
refresh hashing, 512-code-point User-Agent bounds, secure/local cookie behavior,
no-store headers, spoofed Forwarded headers, normalized account/IP limits, atomic
concurrent limits, expiration recovery and fail-closed Redis script/connection
errors without session creation. Original migration/schema/registration tests pass.

The developer key script was tested separately on temporary files: matching
3072-bit RSA keys, 0600 private-key permissions, successful public-key derivation,
and overwrite refusal preserving the existing private file. Shell syntax,
Git whitespace, file scope and private-key ignore rules were checked. Build logs
were checked for fixture passwords, encoded password hashes and serialized tokens.
No hosted CI run or real signing-key provisioning was performed.

The initial compile caught an ambiguous RSAKey import, resolved with explicit
Java RSA interface imports. An initial session test assumed an untyped JDBC row
returned OffsetDateTime; it was corrected to use a typed timestamp query. The
final full focused verification above passed. Non-failing output includes the
existing Java-agent warning and Tomcat socket-close messages during test shutdown.
