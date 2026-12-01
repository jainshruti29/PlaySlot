package com.playslot.identity.application.port.out;

import java.util.Optional;
import java.util.UUID;

import com.playslot.identity.application.port.out.AuthenticationSessions.Account;

public interface ProfileStore {
    Optional<Details> read(UUID id);
    boolean rename(UUID id, String displayName);
    Optional<Account> credential(UUID id);
    boolean changePassword(Account verified, String passwordHash);

    record Details(String displayName, String email, boolean emailVerified) {}
}
