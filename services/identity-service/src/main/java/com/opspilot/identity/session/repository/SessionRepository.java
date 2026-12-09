package com.opspilot.identity.session.repository;

import com.opspilot.identity.session.entity.Session;

import java.util.UUID;
import java.util.Optional;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SessionRepository extends JpaRepository<Session, UUID> {
    Optional<Session> findByTokenHash(String tokenHash);
    List<Session> findAllByUserIdAndFamilyId(UUID userId, UUID familyId);
}
