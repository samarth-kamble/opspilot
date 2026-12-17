package com.opspilot.simulator.scenario;

import java.util.List;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

final class ScenarioContracts {
    private ScenarioContracts() {}

    enum Scenario { HEALTHY, INTERNAL_ERROR, UNAVAILABLE, SLOW, TIMEOUT, INTERMITTENT }

    enum Response {
        HEALTHY(200), INTERNAL_ERROR(500), UNAVAILABLE(503);

        final int statusCode;

        Response(int statusCode) {
            this.statusCode = statusCode;
        }
    }

    record ScenarioInput(@NotNull Scenario scenario, @Min(1) @Max(35000) Integer delayMs,
            @Size(min = 2, max = 16) List<@NotNull Response> sequence) {
        @AssertTrue
        public boolean isConsistent() {
            if (scenario == null) return false;
            return switch (scenario) {
                case HEALTHY, INTERNAL_ERROR, UNAVAILABLE -> delayMs == null && sequence == null;
                case SLOW -> delayMs != null && delayMs <= 5000 && sequence == null;
                case TIMEOUT -> delayMs != null && delayMs >= 31000 && sequence == null;
                case INTERMITTENT -> delayMs == null && sequence != null && sequence.contains(Response.HEALTHY)
                        && sequence.stream().anyMatch(response -> response != null && response != Response.HEALTHY);
            };
        }
    }

    record ServiceView(String service, Scenario scenario, Integer delayMs, List<Response> sequence,
            long requestCount, int nextSequenceIndex) {}

    record HealthView(String status) {}
}
