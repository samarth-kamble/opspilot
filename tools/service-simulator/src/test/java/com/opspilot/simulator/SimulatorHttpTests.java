package com.opspilot.simulator;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SimulatorHttpTests {
    private static final HttpClient CLIENT = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(2)).build();
    private static final List<String> SERVICES = List.of("payment", "order", "inventory");

    @LocalServerPort private int port;
    @Autowired private ObjectMapper json;
    @Autowired @Qualifier("delayedResponses") private ThreadPoolTaskExecutor delayedResponses;

    @BeforeEach
    void reset() throws Exception {
        for (String service : SERVICES) {
            assertThat(call("POST", control(service) + "/reset", null).statusCode()).isEqualTo(200);
        }
    }

    @AfterAll
    static void closeClient() {
        CLIENT.shutdownNow();
    }

    @Test
    void servesGetHeadLivenessAndIndependentCounters() throws Exception {
        assertThat(call("GET", "/health", null).body()).isEqualTo("{\"status\":\"UP\"}");
        for (String service : SERVICES) {
            assertThat(call("GET", health(service), null).body()).isEqualTo("{\"status\":\"UP\"}");
            var head = call("HEAD", health(service), null);
            assertThat(head.statusCode()).isEqualTo(200);
            assertThat(head.body()).isEmpty();
            assertThat(count(service)).isEqualTo(2);
        }
        assertThat(json.readTree(call("GET", "/control/services", null).body()).size()).isEqualTo(3);
        assertThat(call("POST", control("payment") + "/reset", null).statusCode()).isEqualTo(200);
        assertThat(count("payment")).isZero();
        assertThat(count("order")).isEqualTo(2);
    }

    @Test
    void supportsFailureRecoveryAndDeterministicIntermittentResponses() throws Exception {
        scenario("payment", "{\"scenario\":\"INTERNAL_ERROR\"}");
        assertThat(call("GET", health("payment"), null).statusCode()).isEqualTo(500);
        scenario("payment", "{\"scenario\":\"UNAVAILABLE\"}");
        assertThat(call("GET", health("payment"), null).statusCode()).isEqualTo(503);
        assertThat(call("GET", health("order"), null).statusCode()).isEqualTo(200);
        scenario("payment", "{\"scenario\":\"INTERMITTENT\",\"sequence\":[\"HEALTHY\",\"INTERNAL_ERROR\",\"UNAVAILABLE\"]}");
        for (int status : List.of(200, 500, 503, 200)) {
            var probe = call("HEAD", health("payment"), null);
            assertThat(probe.statusCode()).isEqualTo(status);
            assertThat(probe.body()).isEmpty();
        }
        assertThat(json.readTree(call("GET", control("payment"), null).body()).get("nextSequenceIndex").asInt())
                .isEqualTo(1);
        scenario("payment", "{\"scenario\":\"HEALTHY\"}");
        assertThat(call("GET", health("payment"), null).statusCode()).isEqualTo(200);
        assertThat(count("payment")).isEqualTo(7);
    }

    @Test
    void delaysSlowResponsesAndRejectsInvalidInputsAndOversizedBodies() throws Exception {
        scenario("payment", "{\"scenario\":\"SLOW\",\"delayMs\":250}");
        long start = System.nanoTime();
        assertThat(call("GET", health("payment"), null).statusCode()).isEqualTo(200);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofMillis(240));

        for (String invalid : List.of("{", "{}", "{\"scenario\":0}", "{\"scenario\":\"HEALTHY\",\"foo\":true}",
                "{\"scenario\":\"SLOW\",\"delayMs\":0}", "{\"scenario\":\"SLOW\",\"delayMs\":5001}",
                "{\"scenario\":\"TIMEOUT\",\"delayMs\":30000}", "{\"scenario\":\"TIMEOUT\",\"delayMs\":35001}",
                "{\"scenario\":\"SLOW\",\"delayMs\":2.5}", "{\"scenario\":\"HEALTHY\",\"delayMs\":5}",
                "{\"scenario\":\"INTERMITTENT\",\"sequence\":[\"HEALTHY\",null]}",
                "{\"scenario\":\"INTERMITTENT\",\"sequence\":[\"HEALTHY\",\"HEALTHY\"]}",
                "{\"scenario\":\"INTERMITTENT\",\"sequence\":[\"HEALTHY\"," + "\"UNAVAILABLE\",".repeat(16) + "\"HEALTHY\"]}")) {
            assertProblem(call("PUT", control("payment") + "/scenario", invalid), 400);
        }
        assertProblem(call("PUT", control("payment") + "/scenario", " ".repeat(4097)), 413);
        var chunked = HttpRequest.newBuilder(uri(port, control("payment") + "/scenario"))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofInputStream(() -> new java.io.ByteArrayInputStream(new byte[]{'{', '}'})))
                .build();
        assertProblem(CLIENT.send(chunked, HttpResponse.BodyHandlers.ofString()), 400);
        assertProblem(call("GET", control("missing"), null), 404);
        assertProblem(call("GET", "/missing", null), 404);
        var foreignOrigin = HttpRequest.newBuilder(uri(port, control("payment") + "/reset"))
                .header("Origin", "https://untrusted.example.test").POST(HttpRequest.BodyPublishers.noBody()).build();
        assertProblem(CLIENT.send(foreignOrigin, HttpResponse.BodyHandlers.ofString()), 403);
    }

    @Test
    void concurrentUpdatesAndProbesPreserveCountsAndIndependentState() throws Exception {
        try (var threads = Executors.newFixedThreadPool(6)) {
            var tasks = new ArrayList<java.util.concurrent.Callable<Void>>();
            for (int i = 0; i < 20; i++) {
                tasks.add(() -> {
                    scenario("payment", "{\"scenario\":\"INTERMITTENT\",\"sequence\":[\"HEALTHY\",\"UNAVAILABLE\"]}");
                    return null;
                });
                tasks.add(() -> {
                    assertThat(call("GET", health("payment"), null).statusCode()).isIn(200, 503);
                    return null;
                });
            }
            for (var future : threads.invokeAll(tasks)) future.get();
        }
        assertThat(count("payment")).isEqualTo(20);
        assertThat(count("order")).isZero();
    }

    @Test
    void timeoutSaturatesOnlyTheDelayPoolAndShutdownInterruptsWorkers() throws Exception {
        try (var running = new SpringApplicationBuilder(ServiceSimulatorApplication.class)
                .properties("spring.main.banner-mode=off").run("--server.port=0", "--server.address=0.0.0.0")) {
            int isolatedPort = ((WebServerApplicationContext) running).getWebServer().getPort();
            var pool = running.getBean("delayedResponses", ThreadPoolTaskExecutor.class);
            var settings = request(isolatedPort, "PUT", control("payment") + "/scenario",
                    "{\"scenario\":\"TIMEOUT\",\"delayMs\":31000}");
            assertThat(CLIENT.send(settings, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200);
            var pending = new ArrayList<java.util.concurrent.CompletableFuture<HttpResponse<String>>>();
            try {
                for (int i = 0; i < 4; i++) {
                    pending.add(CLIENT.sendAsync(request(isolatedPort, "GET", health("payment"), null),
                            HttpResponse.BodyHandlers.ofString()));
                }
                await().atMost(Duration.ofSeconds(5)).until(() -> pool.getActiveCount() == 4);
                assertThat(pending).noneMatch(java.util.concurrent.CompletableFuture::isDone);
                var rejected = CLIENT.send(request(isolatedPort, "GET", health("payment"), null), HttpResponse.BodyHandlers.ofString());
                assertProblem(rejected, 503);
                var reset = CLIENT.send(request(isolatedPort, "POST", control("payment") + "/reset", null), HttpResponse.BodyHandlers.ofString());
                assertThat(reset.statusCode()).isEqualTo(200);
                assertThat(json.readTree(reset.body()).get("requestCount").asLong()).isZero();
                assertThat(CLIENT.send(request(isolatedPort, "GET", health("payment"), null),
                        HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200);
            } finally {
                pending.forEach(future -> future.cancel(true));
                running.close();
            }
            assertThat(pool.getThreadPoolExecutor().isTerminated()).isTrue();
            assertThat(delayedResponses.getActiveCount()).isZero();
        }
    }

    private void assertProblem(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                content -> assertThat(content).startsWith("application/problem+json"));
        assertThat(json.readTree(response.body()).get("status").asInt()).isEqualTo(status);
    }

    private void scenario(String service, String value) throws Exception {
        assertThat(call("PUT", control(service) + "/scenario", value).statusCode()).isEqualTo(200);
    }

    private long count(String service) throws Exception {
        return json.readTree(call("GET", control(service), null).body()).get("requestCount").asLong();
    }

    private HttpResponse<String> call(String method, String path, String body) throws Exception {
        return CLIENT.send(request(port, method, path, body), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpRequest request(int port, String method, String path, String body) {
        return HttpRequest.newBuilder(uri(port, path)).timeout(Duration.ofSeconds(8))
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
                .build();
    }

    private static URI uri(int port, String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    private static String control(String service) {
        return "/control/services/" + service;
    }

    private static String health(String service) {
        return "/services/" + service + "/health";
    }
}
