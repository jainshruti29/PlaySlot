package com.playslot.booking.infrastructure;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.UUID;

import com.playslot.booking.application.port.in.ActiveCourtClaims;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(propagation = Propagation.MANDATORY)
class PostgresActiveCourtClaims implements ActiveCourtClaims {

    private final JdbcTemplate jdbc;

    PostgresActiveCourtClaims(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Claim> overlapping(UUID courtId, Instant from, Instant to, Instant asOf) {
        return jdbc.query("""
            SELECT starts_at, ends_at, kind FROM booking.court_claims
            WHERE court_id = ? AND released_at IS NULL
              AND (kind <> 'HELD' OR hold_expires_at > ?)
              AND tstzrange(starts_at, ends_at, '[)') && tstzrange(?, ?, '[)')
            """, (row, index) -> new Claim(row.getObject(1, OffsetDateTime.class).toInstant(),
                row.getObject(2, OffsetDateTime.class).toInstant(), Kind.valueOf(row.getString(3))),
            courtId, asOf.atOffset(ZoneOffset.UTC), from.atOffset(ZoneOffset.UTC), to.atOffset(ZoneOffset.UTC));
    }

    @Override
    public Map<UUID, List<Claim>> overlapping(List<UUID> courts, Instant from, Instant to, Instant asOf) {
        return new NamedParameterJdbcTemplate(jdbc).query("""
            SELECT court_id, starts_at, ends_at, kind FROM booking.court_claims
            WHERE court_id IN (:courts) AND released_at IS NULL
              AND (kind <> 'HELD' OR hold_expires_at > :asOf)
              AND tstzrange(starts_at, ends_at, '[)') && tstzrange(:from, :to, '[)')
            """, Map.of("courts", courts, "asOf", asOf.atOffset(ZoneOffset.UTC),
                "from", from.atOffset(ZoneOffset.UTC), "to", to.atOffset(ZoneOffset.UTC)), rows -> {
                    var result = new HashMap<UUID, List<Claim>>();
                    while (rows.next()) {
                        result.computeIfAbsent(rows.getObject(1, UUID.class), ignored -> new ArrayList<>())
                            .add(new Claim(rows.getObject(2, OffsetDateTime.class).toInstant(),
                                rows.getObject(3, OffsetDateTime.class).toInstant(), Kind.valueOf(rows.getString(4))));
                    }
                    return result;
                });
    }
}
