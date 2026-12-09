package com.opspilot.identity.persistence;

import java.util.UUID;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface VerificationRepository extends JpaRepository<Verification, UUID> {
    Optional<Verification> findByValueHashAndType(String valueHash, VerificationType type);
}
