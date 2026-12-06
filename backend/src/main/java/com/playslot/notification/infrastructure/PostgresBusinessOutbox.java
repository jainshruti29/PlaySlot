package com.playslot.notification.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import com.playslot.notification.application.port.in.ReadBusinessOutbox.Failure;
import com.playslot.notification.application.port.out.BusinessOutbox;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class PostgresBusinessOutbox implements BusinessOutbox {
    private final JdbcTemplate jdbc;

    PostgresBusinessOutbox(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Claim> claimDue() {
        UUID token = UUID.randomUUID();
        return jdbc.query("""
            WITH due AS (
                SELECT sequence FROM notification.business_outbox
                WHERE status = 'PENDING' AND next_attempt_at <= statement_timestamp()
                ORDER BY next_attempt_at, sequence LIMIT 32 FOR UPDATE SKIP LOCKED
            )
            UPDATE notification.business_outbox e
            SET attempts = e.attempts + 1, lease_token = ?,
                next_attempt_at = statement_timestamp() + interval '1 minute'
            FROM due WHERE e.sequence = due.sequence
            RETURNING e.event_id, e.attempts
            """, (row, index) ->
                new Claim(row.getObject(1, UUID.class), token, row.getInt(2)), token);
    }

    @Override
    public void publish(Claim claim) {
        jdbc.update("""
            WITH owned AS (
                SELECT event_id, occurred_at FROM notification.business_outbox
                WHERE event_id = ? AND lease_token = ? AND status = 'PENDING' FOR UPDATE
            ), acknowledged AS (
                INSERT INTO notification.published_business_events (event_id, published_at)
                SELECT event_id, greatest(occurred_at, statement_timestamp()) FROM owned
                ON CONFLICT (event_id) DO NOTHING
            ), legacy AS (
                UPDATE booking.outbox_events b SET published_at = greatest(b.occurred_at, statement_timestamp())
                FROM owned WHERE b.id = owned.event_id AND b.published_at IS NULL
            )
            UPDATE notification.business_outbox e SET status = 'PUBLISHED', lease_token = NULL, last_error = NULL
            FROM owned WHERE e.event_id = owned.event_id
            """, claim.id(), claim.token());
    }

    @Override
    public boolean recordFailure(Claim claim, String errorCode, boolean terminal) {
        return jdbc.update("""
            UPDATE notification.business_outbox
            SET status = ?, lease_token = NULL, last_error = ?,
                next_attempt_at = statement_timestamp() + interval '1 second' * power(2, least(attempts, 8))
            WHERE event_id = ? AND lease_token = ? AND status = 'PENDING'
            """, terminal ? "FAILED" : "PENDING", errorCode, claim.id(), claim.token()) == 1;
    }

    @Override
    public Counts counts() {
        return jdbc.queryForObject("""
            SELECT count(*) FILTER (WHERE status = 'PENDING'), count(*) FILTER (WHERE status = 'FAILED'),
                min(occurred_at) FILTER (WHERE status = 'PENDING')
            FROM notification.business_outbox WHERE status IN ('PENDING', 'FAILED')
            """, (row, index) -> new Counts(row.getLong(1), row.getLong(2), instant(row, 3)));
    }

    @Override
    public List<Failure> failures(long before, int limit) {
        return jdbc.query("""
            SELECT sequence, event_id, event_type, booking_id, attempts, occurred_at, last_error
            FROM notification.business_outbox WHERE status = 'FAILED' AND sequence < ?
            ORDER BY sequence DESC LIMIT ?
            """, (row, index) -> new Failure(row.getLong(1), row.getObject(2, UUID.class), row.getString(3),
                row.getObject(4, UUID.class), row.getInt(5), instant(row, 6), row.getString(7)), before, limit);
    }

    private static Instant instant(ResultSet row, int column) throws SQLException {
        var value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
