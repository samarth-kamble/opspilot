package com.opspilot.identity.session.repository;

import java.time.Instant;
import java.util.*;
import com.opspilot.identity.session.entity.Session;
import com.opspilot.identity.session.dto.SessionResponse;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface SessionRepository extends JpaRepository<Session, UUID> {
    Optional<Session> findByTokenHash(String tokenHash);
    List<Session> findAllByUserIdAndFamilyId(UUID userId, UUID familyId);
    boolean existsByUserIdAndFamilyId(UUID userId, UUID familyId);

    @Query("select s.userId from Session s where s.tokenHash = :hash")
    Optional<UUID> ownerOfToken(@Param("hash") String hash);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Session s set s.revokedAt = :now, s.updatedAt = :now where s.userId = :user and s.familyId = :family and s.revokedAt is null")
    int revokeFamily(@Param("user") UUID user, @Param("family") UUID family, @Param("now") Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Session s set s.revokedAt = :now, s.updatedAt = :now where s.userId = :user and s.revokedAt is null")
    int revokeAll(@Param("user") UUID user, @Param("now") Instant now);

    @Query(value = """
            SELECT EXISTS (
                SELECT 1 FROM sessions s JOIN users u ON u.id = s.user_id
                WHERE u.id = :user AND u.is_active AND s.revoked_at IS NULL AND s.expires_at > :now
                AND (s.family_id = :sid OR s.family_id = (
                    SELECT old.family_id FROM sessions old WHERE old.id = :sid AND old.user_id = :user
                ))
            )
            """, nativeQuery = true)
    boolean hasActiveLogicalSession(@Param("user") UUID user, @Param("sid") UUID sid, @Param("now") Instant now);

    @Query("""
            select new com.opspilot.identity.session.dto.SessionResponse(
                s.familyId, s.userAgent, s.ipAddress, min(h.createdAt), s.expiresAt)
            from Session s, Session h
            where s.userId = :user and s.revokedAt is null and s.expiresAt > :now
                and h.userId = s.userId and h.familyId = s.familyId
            group by s.familyId, s.userAgent, s.ipAddress, s.expiresAt
            order by min(h.createdAt)
            """)
    List<SessionResponse> activeLogicalSessions(@Param("user") UUID user, @Param("now") Instant now);
    @Query(value = """
            SELECT s.* FROM sessions s JOIN users u ON u.id = s.user_id
            WHERE u.id = :user AND u.is_active AND s.revoked_at IS NULL AND s.expires_at > :now
            AND (s.family_id = :sid OR s.family_id = (
                SELECT old.family_id FROM sessions old WHERE old.id = :sid AND old.user_id = :user))
            """, nativeQuery = true)
    Optional<Session> currentForJwt(@Param("user") UUID user, @Param("sid") UUID sid, @Param("now") Instant now);

    @Modifying(flushAutomatically = true)
    @Query("update Session s set s.activeOrganizationId = null, s.updatedAt = :now where s.activeOrganizationId = :org and s.userId = :user")
    int clearOrganizationForUser(@Param("org") UUID org, @Param("user") UUID user, @Param("now") Instant now);

    @Modifying(flushAutomatically = true)
    @Query("update Session s set s.activeOrganizationId = null, s.updatedAt = :now where s.activeOrganizationId = :org")
    int clearOrganization(@Param("org") UUID org, @Param("now") Instant now);
}
