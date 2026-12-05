package com.playslot.shared.api;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.UUID;

import org.springframework.http.HttpStatus;

public final class CursorToken {
    private static final Instant EARLIEST = Instant.parse("0001-01-01T00:00:00Z");
    private static final Instant LATEST = Instant.parse("9999-12-31T23:59:59.999999Z");

    public record Position(Instant asOf, Instant createdAt, UUID id) {}

    private CursorToken() {}

    public static String encode(String scope, Position position) {
        if (position == null) return null;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
            (scope + "|" + position.asOf() + "|" + position.createdAt() + "|" + position.id())
                .getBytes(StandardCharsets.US_ASCII));
    }

    public static Position decode(String scope, String token, String errorDetail) {
        if (token == null) return null;
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(token), StandardCharsets.US_ASCII).split("\\|", -1);
            if (parts.length != 4 || !scope.equals(parts[0])) throw new IllegalArgumentException();
            Instant asOf = Instant.parse(parts[1]);
            Instant createdAt = Instant.parse(parts[2]);
            if (asOf.isAfter(LATEST) || createdAt.isBefore(EARLIEST) || createdAt.isAfter(asOf)) {
                throw new IllegalArgumentException();
            }
            return new Position(asOf, createdAt, UUID.fromString(parts[3]));
        } catch (IllegalArgumentException | DateTimeParseException invalid) {
            throw new ApiProblemException(HttpStatus.BAD_REQUEST, "INVALID_CURSOR", errorDetail);
        }
    }
}
