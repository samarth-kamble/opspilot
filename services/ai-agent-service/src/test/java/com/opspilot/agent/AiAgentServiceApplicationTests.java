package com.opspilot.agent;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.ai.model.ollama.autoconfigure.OllamaChatProperties;
import org.springframework.ai.model.ollama.autoconfigure.OllamaEmbeddingProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AiAgentServiceApplicationTests {

    private static final AtomicInteger ollamaRequests = new AtomicInteger();
    private static HttpServer ollamaSentinel;

    @DynamicPropertySource
    static void isolateOllama(DynamicPropertyRegistry properties) throws IOException {
        ollamaSentinel = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        ollamaSentinel.createContext("/", exchange -> {
            ollamaRequests.incrementAndGet();
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
        });
        ollamaSentinel.start();
        properties.add("spring.ai.ollama.base-url",
                () -> "http://127.0.0.1:" + ollamaSentinel.getAddress().getPort());
    }

    @AfterAll
    static void verifyNoOllamaCalls() {
        if (ollamaSentinel != null) {
            ollamaSentinel.stop(0);
        }
        assertThat(ollamaRequests.get()).as("startup and health must not contact Ollama").isZero();
    }

    @LocalServerPort
    private int port;

    @Test
    void bindsQwenModelsWithoutInference(@Autowired OllamaChatProperties chat,
            @Autowired OllamaEmbeddingProperties embedding) {
        assertThat(chat.getModel()).isEqualTo("qwen3:4b");
        assertThat(embedding.getModel()).isEqualTo("qwen3-embedding:0.6b");
    }

    @Test
    void exposesHealthAndProbesWithoutExposingEnvironment() throws Exception {
        try (HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5)).build()) {
            for (String endpoint : new String[] {"health", "health/liveness", "health/readiness"}) {
                HttpResponse<String> response = get(client, endpoint);
                assertThat(response.statusCode()).as(endpoint).isEqualTo(200);
                var json = JsonMapper.builder().build();
                var health = json.readTree(response.body());
                assertThat(health.get("status")).as(endpoint).isEqualTo(json.readTree("\"UP\""));
                assertThat(health.has("components")).isFalse();
                assertThat(health.has("details")).isFalse();
            }
            assertThat(get(client, "env").statusCode()).isEqualTo(404);
        }
    }

    private HttpResponse<String> get(HttpClient client, String endpoint) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/actuator/" + endpoint))
                .timeout(Duration.ofSeconds(5)).GET().build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
