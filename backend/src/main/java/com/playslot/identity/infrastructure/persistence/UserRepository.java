package com.playslot.identity.infrastructure.persistence;

import java.util.Optional;
import java.util.UUID;

import com.playslot.identity.domain.AccountEmail;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface UserRepository extends JpaRepository<UserEntity, UUID> {
    Optional<UserEntity> findByEmailNormalized(String normalizedEmail);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from UserEntity u where u.id = :id")
    Optional<UserEntity> lockById(UUID id);

    default Optional<UserEntity> findByEmail(String email) {
        return findByEmailNormalized(AccountEmail.normalize(email));
    }
}
