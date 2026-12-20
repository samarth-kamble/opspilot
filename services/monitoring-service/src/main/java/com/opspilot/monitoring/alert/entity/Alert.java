package com.opspilot.monitoring.alert.entity;

import com.opspilot.monitoring.alert.enums.AlertResolutionReason;
import com.opspilot.monitoring.alert.enums.AlertSeverity;
import com.opspilot.monitoring.alert.enums.AlertSource;
import com.opspilot.monitoring.alert.enums.AlertStatus;
import com.opspilot.monitoring.alert.enums.AlertType;
import com.opspilot.monitoring.common.entity.CreatedUpdatedEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "alerts")
public class Alert extends CreatedUpdatedEntity {
    @Id
    private UUID id;

    private UUID organizationId;

    private UUID serviceId;

    private String fingerprint;

    @Enumerated(EnumType.STRING)
    private AlertSource source;

    @Enumerated(EnumType.STRING)
    private AlertType alertType;

    private String title;

    private String description;

    @Enumerated(EnumType.STRING)
    private AlertSeverity severity;

    @Enumerated(EnumType.STRING)
    private AlertStatus status;

    private long occurrenceCount;

    private Instant firstSeenAt;

    private Instant lastSeenAt;

    private Instant resolvedAt;

    @Enumerated(EnumType.STRING)
    private AlertResolutionReason resolutionReason;

    private Instant acknowledgedAt;
    private UUID acknowledgedBy;

    @Version
    private long version;

    protected Alert() {}

    public UUID getId() {
        return id;
    }

    public UUID getOrganizationId() {
        return organizationId;
    }

    public UUID getServiceId() {
        return serviceId;
    }

    public String getFingerprint() {
        return fingerprint;
    }

    public AlertSource getSource() {
        return source;
    }

    public AlertType getAlertType() {
        return alertType;
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public AlertSeverity getSeverity() {
        return severity;
    }

    public AlertStatus getStatus() {
        return status;
    }

    public long getOccurrenceCount() {
        return occurrenceCount;
    }

    public Instant getFirstSeenAt() {
        return firstSeenAt;
    }

    public Instant getLastSeenAt() {
        return lastSeenAt;
    }

    public Instant getResolvedAt() {
        return resolvedAt;
    }

    public AlertResolutionReason getResolutionReason() {
        return resolutionReason;
    }

    public long getVersion() {
        return version;
    }
}
