package com.playslot.identity.infrastructure.persistence;

import java.io.Serializable;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;

@Embeddable
public record UserRoleId(
    @Column(name = "user_id") UUID userId,
    @Enumerated(EnumType.STRING) @Column(name = "role_code", length = 16) RoleEntity.Code roleCode
) implements Serializable {}
