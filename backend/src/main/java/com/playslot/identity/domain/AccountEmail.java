package com.playslot.identity.domain;

import java.util.Locale;

public final class AccountEmail {

    private AccountEmail() {}

    public static String normalize(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }
}
