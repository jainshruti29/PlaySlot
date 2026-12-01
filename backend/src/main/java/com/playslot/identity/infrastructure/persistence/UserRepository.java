package com.playslot.identity.infrastructure.persistence;

import java.util.Optional;
import java.util.UUID;

import com.playslot.identity.domain.AccountEmail;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRepository extends JpaRepository<UserEntity, UUID> {
    Optional<UserEntity> findByEmailNormalized(String normalizedEmail);

    default Optional<UserEntity> findByEmail(String email) {
        return findByEmailNormalized(AccountEmail.normalize(email));
    }
}
