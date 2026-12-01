package com.playslot.identity.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Optional;

import com.playslot.identity.application.port.in.AuthenticateAccount;
import com.playslot.identity.application.port.out.AccessTokens;
import com.playslot.identity.application.port.out.AuthenticationSessions;
import com.playslot.identity.domain.AccountEmail;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
class AccountAuthentication implements AuthenticateAccount {

    private final AuthenticationSessions sessions;
    private final AccessTokens accessTokens;
    private final PasswordEncoder passwords;
    private final SecureRandom random = new SecureRandom();
    private final String dummyHash;

    AccountAuthentication(AuthenticationSessions sessions, AccessTokens accessTokens, PasswordEncoder passwords) {
        this.sessions = sessions;
        this.accessTokens = accessTokens;
        this.passwords = passwords;
        this.dummyHash = passwords.encode(newRefreshToken());
    }

    @Override
    public Optional<Tokens> login(String email, String password) {
        var account = sessions.findAccount(AccountEmail.normalize(email));
        String hash = account.map(AuthenticationSessions.Account::passwordHash).orElse(dummyHash);
        boolean verified = passwords.matches(password, hash);
        if (!verified || account.isEmpty() || !account.get().active()) {
            return Optional.empty();
        }
        String refresh = newRefreshToken();
        return sessions.open(account.get(), digest(refresh)).map(session -> issue(session, refresh));
    }

    @Override
    public Optional<Tokens> refresh(String refreshToken) {
        String next = newRefreshToken();
        return sessions.rotate(digest(refreshToken), digest(next)).map(session -> issue(session, next));
    }

    @Override
    public void logout(String refreshToken) {
        sessions.revoke(digest(refreshToken));
    }

    private Tokens issue(AuthenticationSessions.Session session, String refresh) {
        return new Tokens(accessTokens.issue(session.userId(), session.id(), session.issuedAt()),
            refresh, AccessTokens.LIFETIME_SECONDS);
    }

    private String newRefreshToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static byte[] digest(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}
