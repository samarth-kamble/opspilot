package com.opspilot.monitoring.service.entity;

import java.util.UUID;

import com.opspilot.monitoring.common.entity.CreatedUpdatedEntity;
import com.opspilot.monitoring.service.enums.ServiceEnvironment;
import com.opspilot.monitoring.service.enums.ServiceType;
import jakarta.persistence.*;

@Entity
@Table(name = "services")
public class MonitoredService extends CreatedUpdatedEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(nullable = false, length = 150)
    private String name;

    @Column(nullable = false, length = 100)
    private String slug;

    @Column(columnDefinition = "text")
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ServiceEnvironment environment;

    @Enumerated(EnumType.STRING)
    @Column(name = "service_type", nullable = false, length = 30)
    private ServiceType serviceType;

    @Column(name = "base_url", columnDefinition = "text")
    private String baseUrl;

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    protected MonitoredService() {
    }

    public MonitoredService(UUID organizationId, String name, String slug, String description,
            ServiceEnvironment environment, ServiceType serviceType, String baseUrl, UUID createdBy) {
        this.organizationId = organizationId;
        this.name = name;
        this.slug = slug;
        this.description = description;
        this.environment = environment;
        this.serviceType = serviceType;
        this.baseUrl = baseUrl;
        this.createdBy = createdBy;
    }

    public UUID getId() {
        return id;
    }

    public UUID getOrganizationId() {
        return organizationId;
    }

    public String getName() {
        return name;
    }

    public String getSlug() {
        return slug;
    }

    public String getDescription() {
        return description;
    }

    public ServiceEnvironment getEnvironment() {
        return environment;
    }

    public ServiceType getServiceType() {
        return serviceType;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public boolean isActive() {
        return active;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public void updateDetails(String name, String slug, String description, ServiceEnvironment environment,
            ServiceType serviceType, String baseUrl) {
        this.name = name;
        this.slug = slug;
        this.description = description;
        this.environment = environment;
        this.serviceType = serviceType;
        this.baseUrl = baseUrl;
    }
}
