package com.playslot.identity.application.port.out;

import java.time.Instant;
import java.util.UUID;

public interface CustomerAccounts {
    boolean create(UUID id, String normalizedEmail, String passwordHash, Instant now);
}
