package com.playslot.identity.infrastructure.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface RefreshSessionRepository extends JpaRepository<RefreshSessionEntity, UUID> {
    List<RefreshSessionEntity> findByUserId(UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from RefreshSessionEntity s where s.id = :id")
    Optional<RefreshSessionEntity> lockById(UUID id);

    @Query("""
        select s.id as sessionId, s.userId as userId from RefreshSessionEntity s
        where s.id = (select t.sessionId from RefreshTokenEntity t where t.credentialDigest = :digest)
        """)
    Optional<FamilyIds> findFamilyByDigest(byte[] digest);

    interface FamilyIds {
        UUID getSessionId();
        UUID getUserId();
    }
}
