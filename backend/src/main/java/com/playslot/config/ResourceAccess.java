package com.playslot.config;

import java.util.UUID;

import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

@Component
public class ResourceAccess {

    public boolean isSelf(Authentication actor, UUID accountId) {
        return actor instanceof JwtAuthenticationToken && actor.isAuthenticated()
            && accountId != null && accountId.toString().equals(actor.getName());
    }

    public boolean isCustomerOwner(Authentication actor, UUID resourceCustomerId) {
        return isSelf(actor, resourceCustomerId) && hasRole(actor, "CUSTOMER");
    }

    /** Supply the active owner account ID from the venue's authoritative membership record. */
    public boolean isVenueOwner(Authentication actor, UUID activeOwnerAccountId) {
        return isSelf(actor, activeOwnerAccountId) && hasRole(actor, "PARTNER");
    }

    public boolean isAdministrator(Authentication actor) {
        return actor instanceof JwtAuthenticationToken && actor.isAuthenticated() && hasRole(actor, "ADMIN");
    }

    private static boolean hasRole(Authentication actor, String role) {
        return actor.getAuthorities().stream().anyMatch(authority -> ("ROLE_" + role).equals(authority.getAuthority()));
    }
}
