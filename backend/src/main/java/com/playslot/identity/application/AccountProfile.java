package com.playslot.identity.application;

import java.util.UUID;

import com.playslot.identity.application.port.in.ReadAccountProfile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

@Service
class AccountProfile implements ReadAccountProfile {

    @Override
    @PreAuthorize("@resourceAccess.isSelf(authentication, #accountId)")
    public View read(UUID accountId) {
        var roles = SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream()
            .map(authority -> authority.getAuthority())
            .filter(authority -> authority.startsWith("ROLE_"))
            .map(authority -> authority.substring("ROLE_".length())).sorted().toList();
        return new View(accountId, roles);
    }

}
