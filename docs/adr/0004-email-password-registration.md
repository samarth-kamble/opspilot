# ADR 0004: Email/password registration (OP-05.2)

- Date: 2026-12-09
- Status: Accepted

## API and transaction

`POST /api/v1/auth/register` accepts JSON `name`, `email`, `password` and returns
HTTP 201 with only `id`, `name`, `email`, `emailVerified`. It does not establish a
session, set an authentication cookie, issue tokens or create an organization.
Email verification remains false; no verification email is sent.

RegisterRequest strips name whitespace and uses the existing User.normalizeEmail
policy before Bean Validation. Name must be nonblank and at most 150 characters;
email must be nonblank, valid and at most 255 characters after normalization.
Passwords are not stripped, case-folded or otherwise normalized. The password
constraint requires at least 15 Unicode code points and at most 72 UTF-8 bytes,
rejecting malformed Unicode and overlong input instead of truncating it. Blank
and missing passwords are rejected separately.

RegistrationService uses constructor injection, method validation and one
transaction for both inserts. It checks the normalized email, encodes the
password, flushes the user insert, then creates the credential account with
`account_id = user.id.toString()`. A failure creating the account rolls back the
user. Database email uniqueness remains authoritative under concurrency. Only
violations of the named users-email unique constraints become 409 conflicts;
unrelated database failures produce a generic 500 and roll back.

No OP-05.1 mappings, migrations or provisioning scripts are changed. All features
remain under the existing Identity base package and default Spring scanning.

## Password storage and response safety

Use the Boot-managed security starter and Spring Security's BCryptPasswordEncoder.
Default cost is 12, configurable with `identity.security.bcrypt-strength` or
`IDENTITY_BCRYPT_STRENGTH`; the encoder validates its supported cost range at
startup. Do not lower the configured cost silently or add custom cryptography.
See [Spring Security password encoding](https://docs.spring.io/spring-security/reference/features/integrations/cryptography.html).

Only the encoded value is persisted in accounts.password_hash. DTOs prevent
entities/hashes from being returned. RegisterRequest excludes its password from
JSON output and overrides its generated toString with a redacted representation.
ProblemDetail responses contain generic messages and validation field/message
pairs, never rejected values, raw exception messages or database diagnostics.
Hibernate SQL/bind/SQL-exception-detail logging is disabled because constraint
failures can include full database rows. Do not enable body/bind logging for
credential operations. No authentication-generated development password is logged.

## Security boundary and errors

The filter chain permits only POST registration and GET health/liveness/readiness.
All other methods/endpoints return 403 ProblemDetail without redirects. Form
login, HTTP Basic and logout mechanisms are disabled; the user-details lookup
always rejects authentication and suppresses Boot's default development account.
The chain retains security headers and CSRF protection, with a narrow registration
path exemption because registration uses no authenticated browser cookies or
server sessions. Request caching is disabled and session creation is stateless.
Revisit this exemption when introducing cookie-based authentication.
See [Spring Security CSRF exemptions](https://docs.spring.io/spring-security/reference/servlet/exploits/csrf.html).

- 400: validation failure or malformed JSON.
- 409: normalized email already exists, including concurrent insertion.
- 403: endpoint/method denied by security.
- 500: sanitized unexpected failure; no persistence details returned.

## Verification and remaining scope

On 2026-12-09, `./mvnw -B -ntp -pl services/identity-service -am clean verify`
passed 18 tests (7 original persistence tests, 8 registration integration tests,
3 password unit tests), with zero failures/errors/skips and an executable JAR.
PostgreSQL tests verified the real HTTP API, cost-12 hashing/matching, response
field exclusion, normalization, duplicate checks, byte boundaries, rollback and
default-deny rules. A repository spy barrier made both concurrent requests pass
the initial email check: PostgreSQL resolved the race to one 201, one 409 and
exactly one user/account pair. A test-only database trigger rejected account
insertion to verify rollback. All original Flyway migrations/mappings were
preserved and revalidated. Tests use a shared disposable PostgreSQL instance;
Spring contexts close between classes and Testcontainers reaps the database.
The health test now expects 403 for `/actuator/env`, following the new policy.

No plaintext test password, BCrypt hash or generated security password was found
in the build log. Git whitespace and file-scope checks passed. Hosted CI was not
run. Non-failing output included repository metadata HTTP 401 warnings, Mockito's
Java-agent warning and Tomcat AsynchronousCloseException messages during test
context shutdown; compilation, requests, tests and packaging succeeded.

Rate limiting/abuse protection, login/JWT/refresh tokens, OAuth, email delivery,
password reset and organization creation remain outside this task. The explicit
409 contract discloses duplicate-email status; revisit enumeration behavior when
defining the broader authentication policy.

## Manual local check

After exporting the existing identity database environment variables and running
the OP-05.1 provisioning command if needed:

```sh
java -jar services/identity-service/target/identity-service-0.0.1-SNAPSHOT.jar
```

In another terminal, using a disposable development account:

```sh
curl -i http://localhost:8081/api/v1/auth/register \
  -H 'Content-Type: application/json' \
  --data-binary @- <<'JSON'
{"name":"Test User","email":"test-user@example.com","password":"Example-only-passphrase-123!"}
JSON
curl -i http://localhost:8081/actuator/health
curl -i http://localhost:8081/api/v1/users
```

Expect 201 with four public fields, 200 health and 403 respectively. Repeating
registration for the same normalized email returns 409. Use real secrets through
an appropriately protected client rather than reusing this example password.
