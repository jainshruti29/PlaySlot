package com.playslot.identity.application;

import java.time.Clock;
import java.util.UUID;

import com.playslot.identity.application.port.in.RegisterCustomer;
import com.playslot.identity.application.port.out.CustomerAccounts;
import com.playslot.identity.domain.AccountEmail;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
class CustomerRegistration implements RegisterCustomer {

    private final CustomerAccounts accounts;
    private final PasswordEncoder passwords;
    private final Clock clock;

    CustomerRegistration(CustomerAccounts accounts, PasswordEncoder passwords, Clock clock) {
        this.accounts = accounts;
        this.passwords = passwords;
        this.clock = clock;
    }

    @Override
    public boolean register(String email, String password) {
        return accounts.create(UUID.randomUUID(), AccountEmail.normalize(email), passwords.encode(password), clock.instant());
    }
}
