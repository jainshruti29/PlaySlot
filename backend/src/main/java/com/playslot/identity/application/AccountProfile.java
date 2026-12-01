package com.playslot.identity.application;

import java.util.UUID;

import com.playslot.identity.application.port.in.ManageAccountProfile;
import com.playslot.identity.application.port.out.ProfileStore;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
@PreAuthorize("@resourceAccess.isSelf(authentication, #accountId)")
class AccountProfile implements ManageAccountProfile {

    private final ProfileStore profiles;
    private final PasswordEncoder passwords;

    AccountProfile(ProfileStore profiles, PasswordEncoder passwords) {
        this.profiles = profiles;
        this.passwords = passwords;
    }

    @Override
    public View read(UUID accountId) {
        var details = profiles.read(accountId).orElseThrow(() -> new AccessDeniedException("Profile unavailable."));
        var roles = SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream()
            .map(authority -> authority.getAuthority())
            .filter(authority -> authority.startsWith("ROLE_"))
            .map(authority -> authority.substring("ROLE_".length())).sorted().toList();
        return new View(accountId, roles, details.displayName(), details.email(), details.emailVerified());
    }

    @Override
    public boolean rename(UUID accountId, String displayName) {
        return profiles.rename(accountId, displayName);
    }

    @Override
    public boolean changePassword(UUID accountId, String currentPassword, String newPassword) {
        var account = profiles.credential(accountId).orElse(null);
        return account != null && account.active() && !currentPassword.equals(newPassword)
            && passwords.matches(currentPassword, account.passwordHash())
            && profiles.changePassword(account, passwords.encode(newPassword));
    }
}
