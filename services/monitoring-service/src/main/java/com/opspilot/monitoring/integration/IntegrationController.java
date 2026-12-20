package com.opspilot.monitoring.integration;

import java.io.IOException;
import java.net.URI;
import java.util.Locale;
import java.util.UUID;
import com.opspilot.monitoring.exception.MonitoringProblems.Rejected;
import com.opspilot.monitoring.integration.WebhookContracts.*;
import com.opspilot.monitoring.security.MonitoringPrincipal;
import com.opspilot.monitoring.service.api.ServiceContracts.PageView;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/v1/alert-integrations")
class IntegrationController {
    private static final int MAX_BYTES=16*1024;
    private final IntegrationManagement integrations;
    private final WebhookIngestion ingestion;
    private final Validator validator;
    private final ObjectMapper json;
    private final MeterRegistry metrics;

    IntegrationController(IntegrationManagement integrations,WebhookIngestion ingestion,Validator validator,ObjectMapper json,MeterRegistry metrics) {
        this.integrations=integrations;
        this.ingestion=ingestion;
        this.validator=validator;
        this.json=json;
        this.metrics=metrics;
    }

    @PostMapping
    ResponseEntity<Issued> create(@AuthenticationPrincipal Jwt jwt,@Valid @RequestBody Create input) {
        var issued=integrations.create(tenant(jwt),input);
        return ResponseEntity.created(URI.create("/api/v1/alert-integrations/"+issued.integration().id()))
                .cacheControl(CacheControl.noStore()).body(issued);
    }

    @GetMapping
    PageView<Integration> list(@AuthenticationPrincipal Jwt jwt,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return integrations.list(tenant(jwt),page,size);
    }

    @GetMapping("/{id}")
    Integration detail(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id) { return integrations.detail(tenant(jwt),id); }

    @PostMapping("/{id}/rotate-token")
    ResponseEntity<Issued> rotate(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(integrations.rotate(tenant(jwt),id));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void disable(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id) { integrations.disable(tenant(jwt),id); }

    @PostMapping(value="/{id}/events",consumes="application/json")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Receipt deliver(@PathVariable UUID id,HttpServletRequest request) throws IOException {
        if (request.getContentLengthLong()>MAX_BYTES) throw tooLarge();
        byte[] body=request.getInputStream().readNBytes(MAX_BYTES+1);
        if (body.length>MAX_BYTES) throw tooLarge();
        Event event;
        try {
            var tree=json.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readTree(body);
            if (tree==null || !tree.isObject() || !tree.path("sequence").isIntegralNumber()
                    || !tree.path("sequence").canConvertToLong()) throw invalid();
            for (String field : new String[]{"eventId","conditionKey","status","severity","title","occurredAt"})
                if (!tree.path(field).isString()) throw invalid();
            if(tree.hasNonNull("description") && !tree.get("description").isString()) throw invalid();
            event=json.treeToValue(tree,Event.class);
        } catch (JacksonException malformed) { throw invalid(); }
        if (!validator.validate(event).isEmpty()) throw invalid();
        var digest=(byte[])request.getAttribute(WebhookSecurity.DIGEST);
        if (digest==null) throw IntegrationManagement.unauthorized();
        var receipt=ingestion.accept(id,digest,event);
        metrics.counter("monitoring.webhook.deliveries","outcome",receipt.disposition().toLowerCase(Locale.ROOT)).increment();
        return receipt;
    }

    @ExceptionHandler(org.springframework.web.ErrorResponseException.class)
    ResponseEntity<org.springframework.http.ProblemDetail> deliveryLimit(org.springframework.web.ErrorResponseException error) {
        return ResponseEntity.status(error.getStatusCode()).headers(error.getHeaders()).body(error.getBody());
    }

    private static Rejected invalid() { return new Rejected(HttpStatus.BAD_REQUEST,"Invalid webhook payload."); }
    private static Rejected tooLarge() { return new Rejected(HttpStatus.PAYLOAD_TOO_LARGE,"Webhook payload too large."); }
    private UUID tenant(Jwt jwt) { return MonitoringPrincipal.from(jwt).organizationId(); }
}
