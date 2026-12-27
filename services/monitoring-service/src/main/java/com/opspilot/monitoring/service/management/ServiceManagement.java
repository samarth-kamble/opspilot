package com.opspilot.monitoring.service.management;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

import com.opspilot.monitoring.exception.MonitoringProblems.Rejected;
import com.opspilot.monitoring.healthcheck.entity.HealthCheckConfig;
import com.opspilot.monitoring.healthcheck.enums.HealthCheckMethod;
import com.opspilot.monitoring.healthcheck.repository.HealthCheckConfigRepository;
import com.opspilot.monitoring.healthcheck.repository.HealthCheckResultRepository;
import com.opspilot.monitoring.healthstate.entity.ServiceHealthState;
import com.opspilot.monitoring.healthstate.enums.HealthStatus;
import com.opspilot.monitoring.healthstate.repository.ServiceHealthStateRepository;
import com.opspilot.monitoring.security.MonitoringPrincipal;
import com.opspilot.monitoring.service.api.ServiceContracts.*;
import com.opspilot.monitoring.service.cache.ServiceMetadataCache.Changed;
import org.springframework.context.ApplicationEventPublisher;
import com.opspilot.monitoring.service.entity.MonitoredService;
import com.opspilot.monitoring.service.enums.ServiceEnvironment;
import com.opspilot.monitoring.service.enums.ServiceType;
import com.opspilot.monitoring.service.repository.MonitoredServiceRepository;
import jakarta.persistence.criteria.Predicate;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import com.opspilot.monitoring.healthtransition.AdministrativeTransitions;
import static com.opspilot.monitoring.healthtransition.enums.HealthTransitionEventType.*;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ServiceManagement {
    private static final Pattern SLUG = Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)*$");
    private final MonitoredServiceRepository services;
    private final HealthCheckConfigRepository configs;
    private final ServiceHealthStateRepository states;
    private final HealthCheckResultRepository results;

    private final AdministrativeTransitions transitions;
    private final ApplicationEventPublisher events;

    public ServiceManagement(MonitoredServiceRepository services, HealthCheckConfigRepository configs,
            ServiceHealthStateRepository states, HealthCheckResultRepository results, AdministrativeTransitions transitions,
            ApplicationEventPublisher events) {
        this.transitions = transitions;
        this.events = events;
        this.services = services;
        this.configs = configs;
        this.states = states;
        this.results = results;
    }

    @Transactional
    public ServiceView register(MonitoringPrincipal principal, Registration input) {
        var service = new MonitoredService(principal.organizationId(), name(input.name()), slug(input.slug()),
                input.description(), input.environment(), input.serviceType(), optionalUrl(input.baseUrl()), principal.userId());
        saveDetails(service);
        states.saveAndFlush(new ServiceHealthState(principal.organizationId(), service.getId()));
        return ServiceView.from(service);
    }

    @Transactional(readOnly = true)
    public PageView<ServiceView> list(UUID tenant, String search, ServiceEnvironment environment,
            ServiceType serviceType, HealthStatus status, boolean includeInactive, int page, int size) {
        PageRequest pagination = page(page, size).withSort(Sort.by("id"));
        if (search != null && search.length() > 150) throw invalid("Search must be at most 150 characters.");
        String term = search == null ? "" : search.strip().toLowerCase(Locale.ROOT);
        String pattern = "%" + term.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        Specification<MonitoredService> filters = (root, query, criteria) -> {
            var predicates = new ArrayList<Predicate>();
            predicates.add(criteria.equal(root.get("organizationId"), tenant));
            if (!includeInactive) predicates.add(criteria.isTrue(root.get("active")));
            if (environment != null) predicates.add(criteria.equal(root.get("environment"), environment));
            if (serviceType != null) predicates.add(criteria.equal(root.get("serviceType"), serviceType));
            if (!term.isEmpty()) predicates.add(criteria.or(
                    criteria.like(criteria.lower(root.get("name")), pattern, '!'),
                    criteria.like(criteria.lower(root.get("slug")), pattern, '!')));
            if (status != null) {
                var matching = query.subquery(Integer.class);
                var state = matching.from(ServiceHealthState.class);
                matching.select(criteria.literal(1)).where(criteria.equal(state.get("serviceId"), root.get("id")),
                        criteria.equal(state.get("organizationId"), tenant), criteria.equal(state.get("status"), status));
                predicates.add(criteria.exists(matching));
            }
            return criteria.and(predicates.toArray(Predicate[]::new));
        };
        return PageView.from(services.findBy(filters, query -> query.slice(pagination)).map(ServiceView::from));
    }

    @Transactional(readOnly = true)
    public ServiceView details(UUID tenant, UUID id) {
        return ServiceView.from(find(tenant, id));
    }

    @Transactional
    public ServiceView update(UUID tenant, UUID id, Updates input) {
        var service = lock(tenant, id);
        requireActive(service);
        service.updateDetails(input.name == null ? service.getName() : name(input.name),
                input.slug == null ? service.getSlug() : slug(input.slug),
                input.hasDescription() ? input.description : service.getDescription(),
                input.environment == null ? service.getEnvironment() : input.environment,
                input.serviceType == null ? service.getServiceType() : input.serviceType,
                input.hasBaseUrl() ? optionalUrl(input.baseUrl) : service.getBaseUrl());
        saveDetails(service);
        events.publishEvent(new Changed(tenant, id));
        return ServiceView.from(service);
    }

    @Transactional
    public void deactivate(UUID tenant, UUID id) {
        var service = lock(tenant, id);
        if (!service.isActive()) return;
        service.setActive(false);
        pauseMonitoring(tenant, id, true);
        events.publishEvent(new Changed(tenant, id));
    }

    @Transactional(readOnly = true)
    public ConfigurationView configuration(UUID tenant, UUID id) {
        find(tenant, id);
        return ConfigurationView.from(configs.findByOrganizationIdAndServiceId(tenant, id)
                .orElseThrow(() -> missing("No health check is configured.")));
    }

    @Transactional
    public ConfigurationView configure(UUID tenant, UUID id, ConfigurationInput input) {
        requireActive(lock(tenant, id));
        var state = stateForWrite(tenant, id);
        var existing = configs.findByOrganizationIdAndServiceId(tenant, id);
        var config = existing.orElseGet(() -> new HealthCheckConfig(tenant, id, input.endpointUrl()));
        var before = Settings.from(config);
        var next = before.with(input);
        next.validate(HttpStatus.BAD_REQUEST);
        if (existing.isEmpty() || !before.equals(next)) {
            Instant now = Instant.now();
            if (existing.isPresent()) {
                config.advanceRevision();
                transitions.record(tenant, id, config, MONITORING_RECONFIGURED);
            }
            boolean paused = state.getStatus() == HealthStatus.PAUSED || !config.isEnabled();
            config.configureRequest(next.endpoint(), next.method(), next.min(), next.max());
            config.configureTiming(next.interval(), next.timeout(), next.failures(), next.recoveries());
            config.setEnabled(!paused);
            config.setNextCheckAt(paused ? null : now);
            state.resetObservations(paused ? HealthStatus.PAUSED : HealthStatus.UNKNOWN, now);
            configs.saveAndFlush(config);
        }
        return ConfigurationView.from(config);
    }

    @Transactional
    public HealthView pause(UUID tenant, UUID id) {
        requireActive(lock(tenant, id));
        return HealthView.from(pauseMonitoring(tenant, id, false));
    }

    @Transactional
    public HealthView resume(UUID tenant, UUID id) {
        requireActive(lock(tenant, id));
        var config = configs.findByOrganizationIdAndServiceId(tenant, id)
                .orElseThrow(() -> conflict("Configure a health check before resuming."));
        Settings.from(config).validate(HttpStatus.CONFLICT);
        var state = stateForWrite(tenant, id);
        if (!config.isEnabled() || state.getStatus() == HealthStatus.PAUSED) {
            Instant now = Instant.now();
            config.advanceRevision();
            transitions.record(tenant, id, config, MONITORING_RESUMED);
            config.setEnabled(true);
            config.setNextCheckAt(now);
            state.resetObservations(HealthStatus.UNKNOWN, now);
            states.flush();
        }
        return HealthView.from(state);
    }

    @Transactional(readOnly = true)
    public HealthView health(UUID tenant, UUID id) {
        var service = find(tenant, id);
        return states.findByOrganizationIdAndServiceId(tenant, id).map(HealthView::from)
                .orElseGet(() -> new HealthView(id, service.isActive() ? HealthStatus.UNKNOWN : HealthStatus.PAUSED,
                        0, 0, null, null, null, null, service.getUpdatedAt(), service.getUpdatedAt()));
    }

    @Transactional(readOnly = true)
    public PageView<ResultView> history(UUID tenant, UUID id, Instant from, Instant to, int page, int size) {
        find(tenant, id);
        if ((from != null && !validHistoryDate(from)) || (to != null && !validHistoryDate(to))) {
            throw invalid("Use history dates between 1970 and 9999.");
        }
        Instant end = to == null ? Instant.now() : to;
        Instant start = from == null ? end.minus(Duration.ofDays(30)) : from;
        if (start.isAfter(end) || Duration.between(start, end).compareTo(Duration.ofDays(90)) > 0)
            throw invalid("Choose a history range of at most 90 days.");
        return PageView.from(results.findByOrganizationIdAndServiceIdAndCheckedAtBetweenOrderByCheckedAtDescIdDesc(
                tenant, id, start, end, page(page, size)).map(ResultView::from));
    }

    private ServiceHealthState pauseMonitoring(UUID tenant, UUID id, boolean deactivating) {
        var state = stateForWrite(tenant, id);
        var existing = configs.findByOrganizationIdAndServiceId(tenant, id);
        if (existing.isEmpty() && (deactivating || state.getStatus() != HealthStatus.PAUSED)) {
            transitions.record(tenant, id, null, deactivating ? SERVICE_DEACTIVATED : MONITORING_PAUSED);
        }
        existing.ifPresent(config -> {
            if (deactivating || config.isEnabled() || state.getStatus() != HealthStatus.PAUSED) {
                config.advanceRevision();
                transitions.record(tenant, id, config, deactivating ? SERVICE_DEACTIVATED : MONITORING_PAUSED);
            }
            config.setEnabled(false);
            config.setNextCheckAt(null);
        });
        state.changeStatus(HealthStatus.PAUSED, Instant.now());
        states.flush();
        return state;
    }

    private MonitoredService find(UUID tenant, UUID id) {
        return services.findByOrganizationIdAndId(tenant, id).orElseThrow(() -> missing("Service not found."));
    }

    private MonitoredService lock(UUID tenant, UUID id) {
        return services.lockByTenantAndId(tenant, id).orElseThrow(() -> missing("Service not found."));
    }

    private ServiceHealthState stateForWrite(UUID tenant, UUID id) {
        // The caller holds the service lock, including when initializing a pre-API service.
        return states.findByOrganizationIdAndServiceId(tenant, id)
                .orElseGet(() -> states.save(new ServiceHealthState(tenant, id)));
    }

    private void saveDetails(MonitoredService service) {
        try {
            services.saveAndFlush(service);
        } catch (DataIntegrityViolationException failure) {
            if (failure.getCause() instanceof ConstraintViolationException constraint
                    && "services_organization_slug_unique".equals(constraint.getConstraintName())) {
                throw conflict("A service with that slug already exists.");
            }
            throw failure;
        }
    }

    private static String name(String value) {
        String name = value.strip();
        if (name.isBlank()) throw invalid("Enter a service name.");
        return name;
    }

    private static String slug(String value) {
        String slug = value.strip().toLowerCase(Locale.ROOT);
        if (slug.length() > 100 || !SLUG.matcher(slug).matches()) throw invalid("Enter a valid service slug.");
        return slug;
    }

    private static String optionalUrl(String url) {
        return url == null ? null : EndpointPolicy.checkedUrl(url);
    }

    private static void requireActive(MonitoredService service) {
        if (!service.isActive()) throw conflict("This service is inactive.");
    }

    private static PageRequest page(int page, int size) {
        if (page < 0 || page > 1000 || size < 1 || size > 100) throw invalid("Invalid page or page size.");
        return PageRequest.of(page, size);
    }

    private static boolean validHistoryDate(Instant value) {
        return !value.isBefore(Instant.EPOCH) && value.isBefore(Instant.parse("9999-12-31T23:59:59.999999999Z"));
    }

    private static Rejected invalid(String message) { return new Rejected(HttpStatus.BAD_REQUEST, message); }
    private static Rejected missing(String message) { return new Rejected(HttpStatus.NOT_FOUND, message); }
    private static Rejected conflict(String message) { return new Rejected(HttpStatus.CONFLICT, message); }

    private record Settings(String endpoint, HealthCheckMethod method, int min, int max,
            int interval, int timeout, int failures, int recoveries) {
        static Settings from(HealthCheckConfig config) {
            return new Settings(config.getEndpointUrl(), config.getMethod(), config.getExpectedStatusMin(),
                    config.getExpectedStatusMax(), config.getIntervalSeconds(), config.getTimeoutMs(),
                    config.getFailureThreshold(), config.getRecoveryThreshold());
        }

        Settings with(ConfigurationInput input) {
            return new Settings(input.endpointUrl() == null ? endpoint : input.endpointUrl(),
                    input.method() == null ? method : input.method(), supplied(input.expectedStatusMin(), min),
                    supplied(input.expectedStatusMax(), max), supplied(input.intervalSeconds(), interval),
                    supplied(input.timeoutMs(), timeout), supplied(input.failureThreshold(), failures),
                    supplied(input.recoveryThreshold(), recoveries));
        }

        void validate(HttpStatus failureStatus) {
            try {
                EndpointPolicy.checkedUrl(endpoint);
            } catch (Rejected invalidUrl) {
                throw new Rejected(failureStatus, invalidUrl.getMessage());
            }
            if (min < 100 || max > 599 || min > max || interval < 10 || interval > 3600
                    || timeout < 100 || timeout > 30000 || timeout >= interval * 1000
                    || failures < 1 || failures > 10 || recoveries < 1 || recoveries > 10)
                throw new Rejected(failureStatus, "Health check settings are outside the allowed range.");
        }

        private static int supplied(Integer value, int previous) { return value == null ? previous : value; }
    }
}
