package com.playslot.identity.application.port.in;

public interface AccountRecovery {
    enum Purpose { VERIFY_EMAIL, RESET_PASSWORD }

    void request(Purpose purpose, String email, String source);
    boolean confirm(Purpose purpose, String token, String newPassword, String source);
}
