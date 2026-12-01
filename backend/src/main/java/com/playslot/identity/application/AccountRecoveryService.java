package com.playslot.identity.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.concurrent.RejectedExecutionException;

import com.playslot.identity.application.port.in.AccountRecovery;
import com.playslot.identity.application.port.out.RecoveryMail;
import com.playslot.identity.application.port.out.RecoveryStore;
import com.playslot.identity.domain.AccountEmail;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
class AccountRecoveryService implements AccountRecovery {

    private static final Logger LOG = LoggerFactory.getLogger(AccountRecoveryService.class);
    private final RecoveryStore store;
    private final RecoveryMail mail;
    private final PasswordEncoder passwords;
    private final TaskExecutor executor;
    private final SecureRandom random = new SecureRandom();

    AccountRecoveryService(RecoveryStore store, RecoveryMail mail, PasswordEncoder passwords,
                           @Qualifier("recoveryExecutor") TaskExecutor executor) {
        this.store = store;
        this.mail = mail;
        this.passwords = passwords;
        this.executor = executor;
    }

    @Override
    public void request(Purpose purpose, String email, String source) {
        String normalized = AccountEmail.normalize(email);
        if (!store.allow(digest("request:source:" + source), 30)
            || !store.allow(digest(purpose + ":email:" + normalized), 3)) {
            return;
        }
        try {
            executor.execute(() -> sendChallenge(purpose, normalized));
        } catch (RejectedExecutionException ignored) {
            LOG.warn("Account challenge delivery queue is full");
        }
    }

    @Override
    public boolean confirm(Purpose purpose, String token, String newPassword, String source) {
        if (!store.allow(digest("confirm:source:" + source), 30)) {
            return false;
        }
        String passwordHash = purpose == Purpose.RESET_PASSWORD ? passwords.encode(newPassword) : null;
        return store.consume(purpose, digest(token), passwordHash);
    }

    private void sendChallenge(Purpose purpose, String email) {
        try {
            byte[] secret = new byte[32];
            random.nextBytes(secret);
            String token = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
            Duration lifetime = Duration.ofMinutes(purpose == Purpose.RESET_PASSWORD ? 15 : 60);
            if (store.issue(purpose, email, digest(token), lifetime)) {
                mail.send(purpose, email, token, lifetime);
            }
        } catch (RuntimeException exception) {
            LOG.warn("Account challenge issuance or delivery failed ({})", exception.getClass().getSimpleName());
        }
    }

    private static byte[] digest(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
