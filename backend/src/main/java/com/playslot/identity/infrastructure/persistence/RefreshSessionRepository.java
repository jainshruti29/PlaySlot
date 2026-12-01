package com.playslot.identity.infrastructure.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RefreshSessionRepository extends JpaRepository<RefreshSessionEntity, UUID> {
    List<RefreshSessionEntity> findByUserId(UUID userId);
}
