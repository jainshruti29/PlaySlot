package com.playslot.identity.infrastructure.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RoleRepository extends JpaRepository<RoleEntity, RoleEntity.Code> {
}
