package com.playslot.identity.application.port.out;

import java.time.Duration;
import com.playslot.identity.application.port.in.AccountRecovery.Purpose;

public interface RecoveryStore {
    boolean allow(byte[] bucket, int limit);
    boolean issue(Purpose purpose, String email, byte[] digest, Duration lifetime);
    boolean consume(Purpose purpose, byte[] digest, String passwordHash);
}
