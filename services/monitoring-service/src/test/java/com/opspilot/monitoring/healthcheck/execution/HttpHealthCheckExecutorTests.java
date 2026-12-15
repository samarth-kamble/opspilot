package com.opspilot.monitoring.healthcheck.execution;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SNIMatcher;
import javax.net.ssl.SNIServerName;
import javax.net.ssl.SSLContext;

import com.opspilot.monitoring.healthcheck.execution.HttpHealthCheckExecutor.Request;
import com.opspilot.monitoring.healthcheck.enums.HealthCheckMethod;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsParameters;
import com.sun.net.httpserver.HttpsServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static com.opspilot.monitoring.healthcheck.execution.HealthCheckOutcome.ErrorCategory.*;
import static com.opspilot.monitoring.healthcheck.execution.HealthCheckOutcome.Kind.*;
import static org.assertj.core.api.Assertions.assertThat;

class HttpHealthCheckExecutorTests {
    private static final String HOST = "probe.invalid";
    private static final InetAddress LOOPBACK = InetAddress.ofLiteral("127.0.0.1");

    @Test
    void executesGetAndHeadOnThePinnedSocketWithTheOriginalHostAndNoCredentials() throws Exception {
        var observedMethod = new AtomicReference<String>();
        var observedHost = new AtomicReference<String>();
        var observedTarget = new AtomicReference<String>();
        var receivedCredentials = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress(LOOPBACK, 0), 0);
        server.createContext("/check", exchange -> {
            observedMethod.set(exchange.getRequestMethod());
            observedHost.set(exchange.getRequestHeaders().getFirst("Host"));
            observedTarget.set(exchange.getRequestURI().toString());
            receivedCredentials.set(exchange.getRequestHeaders().getFirst("Authorization"));
            respond(exchange, 204);
        });
        server.start();
        int port = server.getAddress().getPort();
        try (var executor = local(port)) {
            for (var method : HealthCheckMethod.values()) {
                Instant started = Instant.now();
                var observation = executor.execute(request(port, "/check?a=ready", method, 2000))
                        .block(Duration.ofSeconds(5));
                assertThat(observation.success()).isTrue();
                assertThat(observation.statusCode()).isEqualTo(204);
                assertThat(observation.checkedAt()).isBetween(started, Instant.now());
                assertThat(observation.responseTimeMs()).isNotNegative();
                assertThat(observedHost.get()).isEqualTo(HOST + ":" + port);
                assertThat(observedTarget.get()).isEqualTo("/check?a=ready");
                assertThat(observedMethod.get()).isEqualTo(method.name());
                assertThat(receivedCredentials.get()).isNull();
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void rejectsAChangedDnsAnswerBeforeReconnectingEvenAfterASuccessfulCheck() throws Exception {
        var contacts = new AtomicInteger();
        var lookups = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress(LOOPBACK, 0), 0);
        server.createContext("/", exchange -> {
            contacts.incrementAndGet();
            respond(exchange, 200);
        });
        server.start();
        int port = server.getAddress().getPort();
        try (var executor = new HttpHealthCheckExecutor(policy(port), host -> List.of(
                lookups.incrementAndGet() == 1 ? LOOPBACK : InetAddress.ofLiteral("10.0.0.1")), 2)) {
            assertThat(executor.execute(request(port, "/", HealthCheckMethod.GET, 2000)).block().success()).isTrue();
            var denied = executor.execute(request(port, "/", HealthCheckMethod.GET, 2000)).block();
            assertThat(denied.kind()).isEqualTo(SECURITY_REJECTED);
            assertThat(lookups.get()).isEqualTo(2);
            assertThat(contacts.get()).isEqualTo(1);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void reportsUnexpectedStatusAndRejectsRedirectWithoutFollowingIt() throws Exception {
        AtomicInteger redirectTarget = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress(LOOPBACK, 0), 0);
        server.createContext("/unhealthy", exchange -> respond(exchange, 503));
        server.createContext("/redirect", exchange -> {
            exchange.getResponseHeaders().set("Location", "/target");
            respond(exchange, 302);
        });
        server.createContext("/target", exchange -> {
            redirectTarget.incrementAndGet();
            respond(exchange, 200);
        });
        server.start();
        int port = server.getAddress().getPort();
        try (var executor = local(port)) {
            var failed = executor.execute(request(port, "/unhealthy", HealthCheckMethod.GET, 2000)).block();
            assertThat(failed.kind()).isEqualTo(TARGET_FAILURE);
            assertThat(failed.statusCode()).isEqualTo(503);
            assertThat(failed.errorCategory()).isEqualTo(HTTP_ERROR);
            var redirect = executor.execute(new Request(url(port, "/redirect"), HealthCheckMethod.GET, 300, 399, 2000))
                    .block();
            assertThat(redirect.statusCode()).isEqualTo(302);
            assertThat(redirect.errorCategory()).isEqualTo(HTTP_ERROR);
            assertThat(redirectTarget.get()).isZero();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void separatesDnsFailureConnectionRefusalAndInvalidConfiguration() throws Exception {
        try (var executor = new HttpHealthCheckExecutor(new OutboundDestinationPolicy(false, ""), host -> {
            throw new UnknownHostException("private resolver diagnostic");
        }, 2)) {
            var dnsFailure = executor.execute(new Request("http://probe.invalid", HealthCheckMethod.GET, 200, 299, 500))
                    .block();
            assertThat(dnsFailure.errorCategory()).isEqualTo(DNS_FAILURE);
            assertThat(dnsFailure.errorMessage()).doesNotContain("private", HOST);
            assertThat(executor.execute(new Request("http://probe.invalid", null, 200, 299, 500)).block().kind())
                    .isEqualTo(INTERNAL_FAILURE);
            assertThat(executor.execute(new Request("file:///private", HealthCheckMethod.GET, 200, 299, 500)).block()
                    .kind())
                    .isEqualTo(SECURITY_REJECTED);
        }
        int port;
        try (var closed = new ServerSocket(0, 1, LOOPBACK)) {
            port = closed.getLocalPort();
        }
        try (var executor = local(port)) {
            assertThat(executor.execute(request(port, "/", HealthCheckMethod.GET, 2000)).block().errorCategory())
                    .isEqualTo(CONNECTION_FAILURE);
        }
    }

    @Test
    void deadlineCoversDnsAndSlowResponseHeaders() throws Exception {
        var wait = new CountDownLatch(1);
        try (var executor = new HttpHealthCheckExecutor(new OutboundDestinationPolicy(false, ""), host -> {
            await(wait);
            return List.of(LOOPBACK);
        }, 2)) {
            var dnsTimeout = executor.execute(new Request("http://probe.invalid", HealthCheckMethod.GET, 200, 299, 150))
                    .block();
            assertThat(dnsTimeout.kind()).isEqualTo(INTERNAL_FAILURE);
            assertThat(dnsTimeout.errorCategory()).isEqualTo(TIMEOUT);
        } finally {
            wait.countDown();
        }
        var unblock = new CountDownLatch(1);
        var server = HttpServer.create(new InetSocketAddress(LOOPBACK, 0), 0);
        server.createContext("/", exchange -> {
            await(unblock);
            respond(exchange, 200);
        });
        server.start();
        int port = server.getAddress().getPort();
        try (var executor = local(port)) {
            var timeout = executor.execute(request(port, "/", HealthCheckMethod.GET, 500)).block(Duration.ofSeconds(5));
            assertThat(timeout.kind()).isEqualTo(TARGET_FAILURE);
            assertThat(timeout.errorCategory()).isEqualTo(TIMEOUT);
        } finally {
            unblock.countDown();
            server.stop(0);
        }
    }

    @Test
    void returnsStatusWithoutDrainingTheResponseBodyAndClosesTheConnection() throws Exception {
        var disconnected = new CountDownLatch(1);
        var server = HttpServer.create(new InetSocketAddress(LOOPBACK, 0), 0);
        server.createContext("/stream", exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(200, 0);
                byte[] chunk = new byte[64 * 1024];
                for (int i = 0; i < 256; i++) {
                    exchange.getResponseBody().write(chunk);
                    exchange.getResponseBody().flush();
                }
            } catch (IOException expected) {
                disconnected.countDown();
            }
        });
        server.start();
        int port = server.getAddress().getPort();
        try (var executor = local(port)) {
            assertThat(executor.execute(request(port, "/stream", HealthCheckMethod.GET, 2000)).block().statusCode())
                    .isEqualTo(200);
            assertThat(disconnected.await(3, TimeUnit.SECONDS)).isTrue();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void limitsPendingWorkAndReleasesAdmissionOnCancellation() throws Exception {
        var enteredDns = new CountDownLatch(1);
        var unblock = new CountDownLatch(1);
        var lookups = new AtomicInteger();
        try (var executor = new HttpHealthCheckExecutor(new OutboundDestinationPolicy(false, ""), host -> {
            if (lookups.incrementAndGet() == 1) {
                enteredDns.countDown();
                await(unblock);
            }
            throw new UnknownHostException();
        }, 1)) {
            var request = new Request("http://probe.invalid", HealthCheckMethod.GET, 200, 299, 5000);
            var pending = executor.execute(request).toFuture();
            assertThat(enteredDns.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(executor.execute(request).block().errorCategory()).isEqualTo(CAPACITY_EXCEEDED);
            pending.cancel(true);
            assertThat(executor.execute(request).block(Duration.ofSeconds(5)).errorCategory()).isEqualTo(DNS_FAILURE);
        } finally {
            unblock.countDown();
        }
    }

    @Test
    void sendsOriginalTlsServerNameAndRejectsAnUntrustedCertificate(@TempDir Path temporary) throws Exception {
        var observedSni = new AtomicReference<String>();
        var server = HttpsServer.create(new InetSocketAddress(LOOPBACK, 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(localTlsContext(temporary)) {
            @Override
            public void configure(HttpsParameters parameters) {
                var tls = getSSLContext().getDefaultSSLParameters();
                tls.setSNIMatchers(List.of(new SNIMatcher(0) {
                    @Override
                    public boolean matches(SNIServerName name) {
                        if (name instanceof SNIHostName host)
                            observedSni.set(host.getAsciiName());
                        return true;
                    }
                }));
                parameters.setSSLParameters(tls);
            }
        });
        server.createContext("/", exchange -> respond(exchange, 200));
        server.start();
        int port = server.getAddress().getPort();
        try (var executor = local(port)) {
            var outcome = executor
                    .execute(new Request("https://" + HOST + ":" + port + "/", HealthCheckMethod.GET, 200, 299, 3000))
                    .block();
            assertThat(outcome.errorCategory()).isEqualTo(TLS_ERROR);
            assertThat(observedSni.get()).isEqualTo(HOST);
        } finally {
            server.stop(0);
        }
    }

    private static SSLContext localTlsContext(Path temporary) throws Exception {
        var fixture = temporary.resolve("loopback.p12");
        String password = "ephemeral-test-password";
        String keytool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
        var process = new ProcessBuilder(keytool, "-genkeypair", "-alias", "loopback", "-keyalg", "RSA",
                "-dname", "CN=" + HOST, "-ext", "SAN=dns:" + HOST, "-validity", "1",
                "-storetype", "PKCS12", "-keystore", fixture.toString(), "-storepass", password, "-noprompt")
                .redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        if (!process.waitFor(15, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IllegalStateException("TLS fixture generation timed out");
        }
        assertThat(process.exitValue()).isZero();
        var keys = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(fixture)) {
            keys.load(input, password.toCharArray());
        }
        var managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        managers.init(keys, password.toCharArray());
        var context = SSLContext.getInstance("TLS");
        context.init(managers.getKeyManagers(), null, null);
        return context;
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static void respond(HttpExchange exchange, int status) throws IOException {
        try (exchange) {
            exchange.sendResponseHeaders(status, -1);
        }
    }

    private static OutboundDestinationPolicy policy(int port) {
        return new OutboundDestinationPolicy(true, HOST + ":" + port);
    }

    private static HttpHealthCheckExecutor local(int port) {
        return new HttpHealthCheckExecutor(policy(port), host -> List.of(LOOPBACK), 2);
    }

    private static Request request(int port, String path, HealthCheckMethod method, int timeout) {
        return new Request(url(port, path), method, 200, 299, timeout);
    }

    private static String url(int port, String path) {
        return "http://" + HOST + ":" + port + path;
    }
}
