package com.playslot.identity.application.port.in;

import java.util.Optional;

public interface AuthenticateAccount {
    Optional<Tokens> login(String email, String password);
    Optional<Tokens> refresh(String refreshToken);
    void logout(String refreshToken);

    record Tokens(String accessToken, String refreshToken, long expiresIn) {
        @Override
        public String toString() {
            return "Tokens[redacted]";
        }
    }
}
