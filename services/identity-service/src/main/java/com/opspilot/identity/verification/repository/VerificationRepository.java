package com.opspilot.identity.verification.repository;

import com.opspilot.identity.verification.entity.Verification;
import com.opspilot.identity.verification.enums.VerificationType;

import java.util.UUID;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface VerificationRepository extends JpaRepository<Verification, UUID> {
    Optional<Verification> findByValueHashAndType(String valueHash, VerificationType type);
}
