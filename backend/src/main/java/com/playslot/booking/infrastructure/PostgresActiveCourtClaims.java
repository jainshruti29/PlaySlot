package com.playslot.booking.infrastructure;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.playslot.booking.application.port.in.ActiveCourtClaims;
import org.springframework.jdbc.core.JdbcTemplate;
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
}
