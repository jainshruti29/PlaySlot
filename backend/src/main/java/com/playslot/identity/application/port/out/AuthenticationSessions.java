package com.playslot.identity.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AuthenticationSessions {
    Optional<Account> findAccount(String email);
    Optional<Session> open(Account verified, byte[] digest);
    Optional<Session> rotate(byte[] currentDigest, byte[] nextDigest);
    void revoke(byte[] digest);
    Optional<List<String>> activeRoles(UUID userId, UUID sessionId, Instant now);

    record Account(UUID id, String passwordHash, boolean active) {
        @Override
        public String toString() {
            return "Account[redacted]";
        }
    }

    record Session(UUID id, UUID userId, Instant issuedAt) {}
}
