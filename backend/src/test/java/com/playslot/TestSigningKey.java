package com.playslot;

import java.security.SecureRandom;
import java.util.Base64;

import org.springframework.test.context.DynamicPropertyRegistry;

final class TestSigningKey {

    private TestSigningKey() {}

    static void configure(DynamicPropertyRegistry registry) {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        String key = Base64.getEncoder().encodeToString(bytes);
        registry.add("PLAYSLOT_JWT_SECRET_BASE64", () -> key);
    }
}
