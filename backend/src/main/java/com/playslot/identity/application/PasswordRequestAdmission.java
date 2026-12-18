package com.playslot.identity.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import com.playslot.identity.application.port.in.AdmitPasswordRequest;
import com.playslot.identity.application.port.out.IdentityRequestBudget;
import com.playslot.identity.domain.AccountEmail;
import org.springframework.stereotype.Service;

@Service
class PasswordRequestAdmission implements AdmitPasswordRequest {
    private final IdentityRequestBudget budget;

    PasswordRequestAdmission(IdentityRequestBudget budget) {
        this.budget = budget;
    }

    @Override
    public boolean allowLogin(String email, String source) {
        return allow("login", email, source, 12, 200);
    }

    @Override
    public boolean allowRegistration(String email, String source) {
        return allow("registration", email, source, 6, 100);
    }

    private boolean allow(String operation, String email, String source, int accountLimit, int sourceLimit) {
        return budget.allow(digest(operation + ":source:" + source), sourceLimit)
            && budget.allow(digest(operation + ":email:" + AccountEmail.normalize(email)), accountLimit);
    }

    private static byte[] digest(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
