package com.playslot.identity.application.port.out;

import java.time.Instant;
import java.util.UUID;

public interface AccessTokens {
    long LIFETIME_SECONDS = 600;

    String issue(UUID userId, UUID sessionId, Instant now);
}
