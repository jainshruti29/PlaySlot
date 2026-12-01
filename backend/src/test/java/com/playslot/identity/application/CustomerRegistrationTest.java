package com.playslot.identity.application;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import com.playslot.identity.application.port.out.CustomerAccounts;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CustomerRegistrationTest {

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void passesNormalizedEmailAndEncodedPasswordAndReturnsInsertOutcome(boolean inserted) {
        Instant now = Instant.parse("2030-01-01T00:00:00Z");
        var accounts = mock(CustomerAccounts.class);
        var passwords = mock(PasswordEncoder.class);
        var service = new CustomerRegistration(accounts, passwords, Clock.fixed(now, ZoneOffset.UTC));
        String password = "  test fixture password  ";
        when(passwords.encode(password)).thenReturn("encoded-fixture");
        when(accounts.create(any(), eq("customer@example.test"), eq("encoded-fixture"), eq(now)))
            .thenReturn(inserted);

        assertThat(service.register(" Customer@Example.Test ", password)).isEqualTo(inserted);

        verify(passwords).encode(password);
        verify(accounts).create(any(), eq("customer@example.test"), eq("encoded-fixture"), eq(now));
    }
}
