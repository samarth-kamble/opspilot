package com.opspilot.monitoring.operations;

import java.util.List;
import java.util.UUID;

import com.opspilot.resilience.CorrelationIds;
import com.opspilot.resilience.OperationalSamples;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.*;

class OperationalContextTests {
    @Test
    void clearsRequestContextOnExceptionAndDoesNotInheritItOnNextDispatch() throws Exception {
        var request = new MockHttpServletRequest();
        request.addHeader(CorrelationIds.HEADER, "request.one");
        var filter = new RequestCorrelationFilter();
        assertThatThrownBy(() -> filter.doFilter(request, new MockHttpServletResponse(), (incoming, outgoing) -> {
            assertThat(MDC.get(CorrelationIds.LOG_KEY)).isEqualTo("request.one");
            throw new ServletException("controlled failure");
        })).isInstanceOf(ServletException.class);
        assertThat(MDC.get(CorrelationIds.LOG_KEY)).isNull();
        filter.doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(), (incoming, outgoing) ->
                assertThat(UUID.fromString(MDC.get(CorrelationIds.LOG_KEY))).isNotNull());
        assertThat(MDC.get(CorrelationIds.LOG_KEY)).isNull();
        assertThat(UUID.fromString(CorrelationIds.resolve(List.of("duplicate", "duplicate")))).isNotNull();
    }

    @Test
    void sampleFailuresDoNotMasqueradeAsZeroOrInterruptOtherMeasurements() {
        var metrics = new SimpleMeterRegistry();
        try (var samples = new OperationalSamples(metrics, 30000)
                .add("sample.unavailable", () -> { throw new IllegalStateException("test"); })
                .add("sample.empty", () -> 0)
                .add("sample.age.seconds", () -> 120)) {
            assertThat(metrics.get("sample.empty").gauge().value()).isNaN();
            samples.refresh();
            assertThat(metrics.get("sample.unavailable").gauge().value()).isNaN();
            assertThat(metrics.get("sample.empty").gauge().value()).isZero();
            assertThat(metrics.get("sample.age.seconds").gauge().value()).isEqualTo(120);
            assertThat(metrics.getMeters()).allMatch(meter -> meter.getId().getTags().isEmpty());
        } finally {
            metrics.close();
        }
    }
}
