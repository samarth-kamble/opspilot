# ADR 0014 — Secure HTTP health check executor (OP-06.3A)

- Date: 2026-12-15
- Status: Accepted

## Execution and transport

Monitoring uses Spring WebClient over Reactor Netty with the versions managed
by Spring Boot. The existing application continues to serve requests through
Spring MVC. A caller supplies an immutable snapshot of the endpoint, GET or
HEAD method, expected status range and total timeout. Each subscription starts
one observation. It returns the UTC start timestamp, monotonic elapsed
milliseconds, the HTTP status when received, and an outcome with a stable
error category and sanitized text.

The HTTP status and headers complete an observation. The executor closes the
connection at that point without consuming the response body. There is no
automatic redirect, retry, cookie handling, credential propagation, proxy
inheritance or wire logging. HTTP 3xx is an HTTP error even when the configured
range includes it. No destination or raw exception appears in the outcome.
[Spring WebClient exchange](https://docs.spring.io/spring-framework/reference/web/webflux-webclient/client-exchange.html)
and [Reactor Netty HTTP client](https://projectreactor.io/docs/netty/release/reference/http-client.html)
document the underlying APIs.

## Destination and connection policy

Management and execution share URL syntax validation. It accepts absolute
HTTP(S) URLs with ASCII DNS hostnames and valid ports. It rejects IP literals,
ambiguous authorities, credentials, fragments and local or metadata hostnames
covered by the policy. Execution resolves the hostname again and validates
every returned address before choosing one. Mixed allowed and prohibited
answers fail closed. Oversized answer sets are rejected.

IPv4 special-use ranges such as loopback, private, link-local, carrier-grade
NAT, multicast and documentation space are denied. IPv6 is limited to global
unicast, with special-use, transition and documentation ranges excluded.
IPv4-mapped IPv6 addresses are normalized before checking and connecting.
The deny rules use the
[IANA IPv4](https://www.iana.org/assignments/iana-ipv4-special-registry) and
[IANA IPv6](https://www.iana.org/assignments/iana-ipv6-special-registry)
special-purpose registries as references and deliberately reject some reusable
special-purpose addresses.

The HTTP client is supplied a pre-resolved socket address constructed from the
approved IP bytes and the original normalized DNS hostname. The request uses
only its relative path and query so it cannot replace that socket address.
The transport's resolver is disabled. HTTP Host uses the validated authority.
For HTTPS, Reactor Netty's default secure transport uses the DNS name retained
on the socket address for TLS SNI and hostname verification, and uses the
standard trust configuration for certificate validation. A subsequent change
in DNS cannot change where the connection goes.

## Limits and development

Design for zero pooled idle sockets and zero pending connection acquisitions.
Every observation gets a fresh connection, so connection reuse cannot cross
names or carry an earlier DNS decision into a future check. A shared
16-observation admission limit bounds DNS and network work. DNS runs on four
dedicated threads with a bounded 16-task queue. Saturated work fails immediately.
The 100–30000 ms deadline covers admission to DNS, connection, TLS and response
processing. Connection timeout is capped at three seconds and the HTTP
response timeout uses the configured check timeout. The initial HTTP line is
limited to 2 KiB and headers to 8 KiB. HTTP decoding uses bounded chunks.
The connection is closed on response, timeout or cancellation.

`MONITORING_CHECK_DEVELOPMENT_ALLOWLIST` defaults to empty. It accepts a
comma-separated list of exact DNS host and explicit port pairs such as
`fixture.example.test:9080`. Configure that name to resolve only to loopback
in the local environment. Allowlist activation requires explicitly active
`local-dev` or `test` profiles and rejects activation alongside any other
profile. Every address for an allowlisted host must be loopback, so the
exception cannot permit metadata, private-network or public connections
through that entry. No allowlist exception relaxes TLS validation.

## Error classification and remaining limits

Target failures include DNS lookup failure, connection failure, TLS error,
unexpected HTTP status, redirect status and timeout after destination approval.
Security rejections use `SECURITY_BLOCKED`. Missing or invalid settings,
admission saturation, a DNS-stage deadline and unexpected executor failures are
internal outcomes. Internal and security outcomes must never be used as evidence
that the target is down. Existing persistence error categories remain unchanged.

This is application-level SSRF protection. Deployment still needs egress
controls against private routing, interception and metadata access, and must
keep its special-purpose address policy current. The system resolver may cache
answers and an OS lookup already in progress may outlive cancellation. The
executor validates the answers it receives on each check, bounds resolver work
and never opens a connection after a cancelled lookup. An observation tests
HTTP status and does not verify body content or measure full transfer time.

Scheduling, database result writes, health-state transitions, worker locks,
and configuration-generation fencing are deferred. A future worker must fence
in-flight observations before applying results and implement per-tenant work
limits before enabling scheduled execution.
