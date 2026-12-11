package com.opspilot.identity.verification.repository;

import com.opspilot.identity.verification.entity.Verification;
import com.opspilot.identity.verification.enums.VerificationType;

import java.util.UUID;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface VerificationRepository extends JpaRepository<Verification, UUID> {
    Optional<Verification> findByValueHashAndType(String valueHash, VerificationType type);
    @org.springframework.data.jpa.repository.Query("select v.identifier from Verification v where v.valueHash = :hash and v.type = :type")
    Optional<String> identifierForHash(@org.springframework.data.repository.query.Param("hash") String hash,
            @org.springframework.data.repository.query.Param("type") VerificationType type);

    @org.springframework.data.jpa.repository.Modifying(flushAutomatically = true)
    @org.springframework.data.jpa.repository.Query("update Verification v set v.consumedAt = :now, v.updatedAt = :now where v.identifier = :identifier and v.type = :type and v.consumedAt is null")
    int consumeOutstanding(@org.springframework.data.repository.query.Param("identifier") String identifier,
            @org.springframework.data.repository.query.Param("type") VerificationType type,
            @org.springframework.data.repository.query.Param("now") java.time.Instant now);
}
