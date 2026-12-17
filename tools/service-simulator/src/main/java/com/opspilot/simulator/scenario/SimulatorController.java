package com.opspilot.simulator.scenario;

import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;

import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.request.async.DeferredResult;

import static com.opspilot.simulator.scenario.ScenarioContracts.*;
import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

@RestController
final class SimulatorController {
    private final ServiceScenarios scenarios;
    private final ThreadPoolTaskExecutor delayedResponses;

    SimulatorController(ServiceScenarios scenarios, @Qualifier("delayedResponses") ThreadPoolTaskExecutor delayedResponses) {
        this.scenarios = scenarios;
        this.delayedResponses = delayedResponses;
    }

    @GetMapping("/health")
    HealthView liveness() {
        return new HealthView("UP");
    }

    @GetMapping("/services/{service}/health")
    Object health(@PathVariable String service) {
        var observation = scenarios.next(service);
        if (observation.delayMs() == 0) return respond(observation.response());

        var deferred = new DeferredResult<ResponseEntity<?>>(observation.delayMs() + 2000L);
        var task = new FutureTask<Void>(() -> {
            Thread.sleep(observation.delayMs());
            deferred.setResult(respond(observation.response()));
            return null;
        });
        deferred.onCompletion(() -> task.cancel(true));
        deferred.onTimeout(() -> deferred.setResult(unavailable("The delayed response expired.")));
        try {
            delayedResponses.execute(task);
        } catch (RejectedExecutionException saturated) {
            return unavailable("Delayed response capacity is full.");
        }
        return deferred;
    }

    @GetMapping("/control/services")
    List<ServiceView> services() {
        return scenarios.all();
    }

    @GetMapping("/control/services/{service}")
    ServiceView inspect(@PathVariable String service) {
        return scenarios.inspect(service);
    }

    @PutMapping(path = "/control/services/{service}/scenario", consumes = APPLICATION_JSON_VALUE)
    ServiceView configure(@PathVariable String service, @Valid @RequestBody ScenarioInput input) {
        return scenarios.configure(service, input);
    }

    @PostMapping("/control/services/{service}/reset")
    ServiceView reset(@PathVariable String service) {
        return scenarios.reset(service);
    }

    private static ResponseEntity<HealthView> respond(Response response) {
        return ResponseEntity.status(response.statusCode).cacheControl(CacheControl.noStore())
                .body(new HealthView(response == Response.HEALTHY ? "UP" : "DOWN"));
    }

    private static ResponseEntity<ProblemDetail> unavailable(String detail) {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, detail);
        return ResponseEntity.of(problem).cacheControl(CacheControl.noStore()).build();
    }
}
