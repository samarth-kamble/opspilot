package com.opspilot.resilience;

import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.MDC;

public final class CorrelationIds {
    public static final String HEADER = "X-Correlation-ID";
    public static final String LOG_KEY = "correlation_id";
    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");

    private CorrelationIds() {}

    public static String resolve(List<String> supplied) {
        return supplied.size() == 1 && VALID.matcher(supplied.getFirst()).matches()
                ? supplied.getFirst() : UUID.randomUUID().toString();
    }

    public static Scope bind(String id) {
        String previous = MDC.get(LOG_KEY);
        MDC.put(LOG_KEY, id);
        return () -> {
            if (previous == null) MDC.remove(LOG_KEY);
            else MDC.put(LOG_KEY, previous);
        };
    }

    @FunctionalInterface
    public interface Scope extends AutoCloseable {
        @Override void close();
    }
}
