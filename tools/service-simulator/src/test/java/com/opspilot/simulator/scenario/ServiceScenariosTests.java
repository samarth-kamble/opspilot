package com.opspilot.simulator.scenario;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import static com.opspilot.simulator.scenario.ScenarioContracts.*;
import static org.assertj.core.api.Assertions.assertThat;

class ServiceScenariosTests {
    @Test
    void scenarioChangesPreservePreviousObservationsAndKeepTheSequenceImmutable() {
        var services = new ServiceScenarios();
        var sequence = new ArrayList<>(List.of(Response.HEALTHY, Response.UNAVAILABLE));
        var configured = services.configure("payment", new ScenarioInput(Scenario.INTERMITTENT, null, sequence));
        sequence.set(1, Response.INTERNAL_ERROR);

        assertThat(services.next("payment").response()).isEqualTo(Response.HEALTHY);
        var second = services.next("payment");
        assertThat(services.next("payment").response()).isEqualTo(Response.HEALTHY);
        assertThat(configured.sequence()).containsExactly(Response.HEALTHY, Response.UNAVAILABLE);
        assertThat(services.configure("payment", new ScenarioInput(Scenario.SLOW, 250, null)).requestCount()).isEqualTo(3);
        assertThat(services.next("payment").delayMs()).isEqualTo(250);
        assertThat(second.response()).isEqualTo(Response.UNAVAILABLE);
        assertThat(services.inspect("inventory").requestCount()).isZero();
        assertThat(services.reset("payment")).isEqualTo(new ServiceView("payment", Scenario.HEALTHY, null, null, 0, 0));
    }
}
