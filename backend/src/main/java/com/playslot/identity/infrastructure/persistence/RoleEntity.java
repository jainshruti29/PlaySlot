package com.playslot.identity.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "roles", schema = "identity")
public class RoleEntity {

    public enum Code { CUSTOMER, PARTNER, ADMIN }

    @Id
    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private Code code;

    @Column(name = "display_name", nullable = false, length = 80)
    private String displayName;

    protected RoleEntity() {}

    public String displayName() { return displayName; }
}
