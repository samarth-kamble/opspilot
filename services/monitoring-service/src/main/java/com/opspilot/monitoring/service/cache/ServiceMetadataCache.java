package com.opspilot.monitoring.service.cache;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

import com.opspilot.monitoring.service.api.ServiceContracts.ServiceView;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;

@Component
@EnableConfigurationProperties(ServiceMetadataCache.Settings.class)
public class ServiceMetadataCache {
    @ConfigurationProperties("monitoring.metadata-cache")
    record Settings(boolean enabled, int ttlMs, int jitterMs, int maxBytes) {
        Settings {
            if (ttlMs < 100 || ttlMs > 300000 || jitterMs < 0 || jitterMs > ttlMs || maxBytes < 256 || maxBytes > 32768) {
                throw new IllegalArgumentException("Invalid Monitoring metadata cache limits");
            }
        }
    }

    public record Changed(UUID organizationId, UUID serviceId) {}

    private static final String METRIC = "monitoring.metadata.cache.";
    private static final DefaultRedisScript<String> LOOKUP =
            script("metadata-lookup", String.class);
    private static final DefaultRedisScript<Long> FINISH =
            script("metadata-finish", Long.class);

    private static <T> DefaultRedisScript<T> script(String name, Class<T> result) {
        var script = new DefaultRedisScript<T>();
        script.setLocation(new ClassPathResource("redis/" + name + ".lua"));
        script.setResultType(result);
        return script;
    }

    private final Settings settings;
    private final ObjectProvider<StringRedisTemplate> redis;
    private final ObjectMapper json;
    private final ObjectReader reader;
    private final MeterRegistry metrics;

    ServiceMetadataCache(Settings settings, ObjectProvider<StringRedisTemplate> redis, ObjectMapper json,
            MeterRegistry metrics) {
        this.settings = settings;
        this.redis = redis;
        this.json = json;
        this.reader = json.readerFor(ServiceView.class)
                .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                        DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES, DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES);
        this.metrics = metrics;
    }

    public ServiceView read(UUID organizationId, UUID serviceId, Supplier<ServiceView> database) {
        if (!settings.enabled() || TransactionSynchronizationManager.isActualTransactionActive()) {
            return retrieve(database, "bypass");
        }
        String key = key(organizationId, serviceId);
        String reservation = "!" + UUID.randomUUID();
        String value;
        try {
            int ttl = settings.ttlMs() + ThreadLocalRandom.current().nextInt(settings.jitterMs() + 1);
            value = timed("lookup", () -> redis.getObject().execute(LOOKUP, List.of(key), reservation,
                    Integer.toString(ttl), Integer.toString(settings.maxBytes()),
                    Integer.toString(settings.ttlMs() + settings.jitterMs())));
        } catch (DataAccessException failure) {
            count("failure", "lookup");
            return retrieve(database, "unavailable");
        }
        if (value != null && !value.startsWith("!") && !value.equals("#invalid")) {
            try {
                ServiceView cached = reader.readValue(value);
                if (eligible(cached) && organizationId.equals(cached.organizationId()) && serviceId.equals(cached.id())
                        && cached.name() != null && cached.slug() != null && cached.environment() != null
                        && cached.serviceType() != null && cached.createdBy() != null
                        && cached.createdAt() != null && cached.updatedAt() != null) {
                    count("hit", "lookup");
                    return cached;
                }
            } catch (JacksonException malformed) {
                // Use PostgreSQL for malformed values. They age out under the same TTL.
            }
            count("failure", "decode");
        } else if ("#invalid".equals(value)) {
            count("failure", "decode");
        }

        count("miss", "lookup");
        if (!reservation.equals(value)) return retrieve(database, "miss");
        String serialized = null;
        try {
            var authoritative = retrieve(database, "miss");
            if (eligible(authoritative)) {
                try {
                    String candidate = json.writeValueAsString(authoritative);
                    if (candidate.getBytes(StandardCharsets.UTF_8).length <= settings.maxBytes()) serialized = candidate;
                } catch (JacksonException malformed) {
                    count("failure", "encode");
                }
            }
            return authoritative;
        } finally {
            finish(key, reservation, serialized);
        }
    }

    private static boolean eligible(ServiceView metadata) {
        if (metadata == null) return false;
        if (metadata.baseUrl() == null) return true;
        try {
            var url = URI.create(metadata.baseUrl());
            return url.getHost() != null && url.getRawUserInfo() == null && url.getRawQuery() == null
                    && url.getRawFragment() == null && ("".equals(url.getRawPath()) || "/".equals(url.getRawPath()));
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private void finish(String key, String token, String serialized) {
        String operation = serialized == null ? "release" : "write";
        try {
            Long result = timed(operation, () -> serialized == null
                    ? redis.getObject().execute(FINISH, List.of(key), token)
                    : redis.getObject().execute(FINISH, List.of(key), token, serialized));
            if (serialized != null) count(Long.valueOf(1).equals(result) ? "write" : "superseded", "write");
        } catch (DataAccessException failure) {
            count("failure", operation);
        }
    }

    @TransactionalEventListener
    public void invalidate(Changed changed) {
        if (!settings.enabled()) return;
        try {
            timed("invalidate", () -> redis.getObject().delete(key(changed.organizationId(), changed.serviceId())));
            count("invalidate", "invalidate");
        } catch (DataAccessException failure) {
            count("failure", "invalidate");
        }
    }

    private ServiceView retrieve(Supplier<ServiceView> database, String outcome) {
        count("postgres", outcome);
        return database.get();
    }

    private <T> T timed(String operation, Supplier<T> work) {
        return Timer.builder(METRIC + "duration").tag("operation", operation).register(metrics).record(work);
    }

    private void count(String outcome, String operation) {
        metrics.counter(METRIC + "outcomes", "outcome", outcome, "operation", operation).increment();
    }

    static String key(UUID tenant, UUID service) {
        return "opspilot:monitoring:metadata:v1:" + tenant + ":" + service;
    }
}
