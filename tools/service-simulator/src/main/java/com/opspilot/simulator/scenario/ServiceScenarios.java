package com.opspilot.simulator.scenario;

import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import static com.opspilot.simulator.scenario.ScenarioContracts.*;
import static org.springframework.http.HttpStatus.NOT_FOUND;

@Component
final class ServiceScenarios {
    private static final List<String> SERVICES = List.of("payment", "order", "inventory");
    private final Map<String, State> states = Map.of(
            "payment", new State("payment"), "order", new State("order"), "inventory", new State("inventory"));

    List<ServiceView> all() {
        return SERVICES.stream().map(this::inspect).toList();
    }

    ServiceView inspect(String name) {
        return state(name).view();
    }

    ServiceView configure(String name, ScenarioInput input) {
        return state(name).configure(input);
    }

    ServiceView reset(String name) {
        return state(name).reset();
    }

    Observation next(String name) {
        return state(name).next();
    }

    private State state(String name) {
        var state = states.get(name);
        if (state == null) throw new ResponseStatusException(NOT_FOUND, "Unknown simulated service.");
        return state;
    }

    record Observation(Response response, int delayMs) {}

    private static final class State {
        private final String name;
        private ScenarioInput settings = new ScenarioInput(Scenario.HEALTHY, null, null);
        private long requests;
        private int nextIndex;

        State(String name) {
            this.name = name;
        }

        synchronized ServiceView view() {
            return new ServiceView(name, settings.scenario(), settings.delayMs(), settings.sequence(), requests, nextIndex);
        }

        synchronized ServiceView configure(ScenarioInput input) {
            var sequence = input.sequence() == null ? null : List.copyOf(input.sequence());
            settings = new ScenarioInput(input.scenario(), input.delayMs(), sequence);
            nextIndex = 0;
            return view();
        }

        synchronized ServiceView reset() {
            requests = 0;
            return configure(new ScenarioInput(Scenario.HEALTHY, null, null));
        }

        synchronized Observation next() {
            if (requests < Long.MAX_VALUE) requests++;
            return switch (settings.scenario()) {
                case HEALTHY -> new Observation(Response.HEALTHY, 0);
                case INTERNAL_ERROR -> new Observation(Response.INTERNAL_ERROR, 0);
                case UNAVAILABLE -> new Observation(Response.UNAVAILABLE, 0);
                case SLOW, TIMEOUT -> new Observation(Response.HEALTHY, settings.delayMs());
                case INTERMITTENT -> {
                    Response response = settings.sequence().get(nextIndex);
                    nextIndex = (nextIndex + 1) % settings.sequence().size();
                    yield new Observation(response, 0);
                }
            };
        }
    }
}
