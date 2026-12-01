package com.playslot.identity.application.port.out;

import java.time.Duration;
import com.playslot.identity.application.port.in.AccountRecovery.Purpose;

public interface RecoveryMail {
    void send(Purpose purpose, String email, String token, Duration lifetime);
}
