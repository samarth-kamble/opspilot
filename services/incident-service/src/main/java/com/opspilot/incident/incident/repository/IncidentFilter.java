package com.opspilot.incident.incident.repository;

import java.time.Instant;
import java.util.UUID;

import com.opspilot.incident.incident.enums.*;
import jakarta.validation.constraints.Size;

public record IncidentFilter(Status status, Severity severity, Source source, UUID assignedTo,
                             @Size(max = 200) String search, Instant openedFrom, Instant openedTo) {}
