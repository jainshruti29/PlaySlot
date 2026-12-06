package com.playslot.administration.infrastructure;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import com.playslot.administration.application.port.in.ReadAdminDashboard.Entry;
import com.playslot.administration.application.port.in.ReadAdminDashboard.Section;
import com.playslot.administration.application.port.in.ReadAdminDashboard.Summary;
import com.playslot.administration.application.port.out.AdminDashboardStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class PostgresAdminDashboard implements AdminDashboardStore {
    private final JdbcTemplate jdbc;

    PostgresAdminDashboard(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Summary summary() {
        return jdbc.queryForObject("""
            SELECT statement_timestamp(),
                u.total, u.active, v.total, v.published, v.in_review, b.total, b.confirmed, b.pending,
                (SELECT count(*) FROM payment.reconciliation_checks WHERE finding IS NOT NULL AND resolved_at IS NULL),
                (SELECT count(*) FROM payment.capture_reconciliation),
                (SELECT count(*) FROM booking.court_claims WHERE kind = 'HELD' AND released_at IS NULL
                    AND hold_expires_at <= statement_timestamp()),
                (SELECT count(*) FROM payment.payment_events WHERE status = 'RECEIVED'
                    AND event_type IN ('payment.captured', 'order.paid')),
                (SELECT count(*) FROM payment.refunds WHERE status IN ('PENDING', 'UNKNOWN', 'SUBMITTED'))
            FROM (SELECT count(*) AS total, count(*) FILTER (WHERE status = 'ACTIVE') AS active FROM identity.users) u
            CROSS JOIN (SELECT count(*) AS total, count(*) FILTER (WHERE publication_state = 'PUBLISHED') AS published,
                count(*) FILTER (WHERE approval_state = 'IN_REVIEW') AS in_review FROM catalog.venues) v
            CROSS JOIN (SELECT count(*) AS total, count(*) FILTER (WHERE status = 'CONFIRMED') AS confirmed,
                count(*) FILTER (WHERE status = 'PENDING_PAYMENT') AS pending FROM booking.bookings) b
            """, (row, index) -> new Summary(row.getObject(1, OffsetDateTime.class).toInstant(),
                row.getLong(2), row.getLong(3), row.getLong(4), row.getLong(5), row.getLong(6),
                row.getLong(7), row.getLong(8), row.getLong(9), row.getLong(10), row.getLong(11),
                row.getLong(12), row.getLong(13), row.getLong(14)));
    }

    @Override
    public List<Entry> entries(Section section, int offset, int limit) {
        String sql = switch (section) {
            case VENUES -> """
                SELECT id, name, approval_state, publication_state, created_at, null::bigint
                FROM catalog.venues ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?
                """;
            case BOOKINGS -> """
                SELECT b.id, c.name, b.status, v.name, b.created_at, b.total_paise
                FROM (SELECT id, court_id, status, created_at, total_paise
                    FROM booking.bookings ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?) b
                JOIN catalog.courts c ON c.id = b.court_id JOIN catalog.venues v ON v.id = c.venue_id
                ORDER BY b.created_at DESC, b.id DESC
                """;
            case PAYMENT_EXCEPTIONS -> """
                SELECT record_id, source, finding, context, opened_at, null::bigint FROM (
                    SELECT subject_id AS record_id, 'RECONCILIATION' AS source, finding,
                        subject_type AS context, opened_at, subject_id::text AS tie, provider_account_id AS account
                    FROM payment.reconciliation_checks WHERE finding IS NOT NULL AND resolved_at IS NULL
                    UNION ALL
                    SELECT payment_attempt_id, 'CAPTURE_REVIEW', reason_code, 'CAPTURE', opened_at,
                        provider_event_id, provider_account_id FROM payment.capture_reconciliation
                ) exceptions ORDER BY opened_at DESC, source, context, tie, account LIMIT ? OFFSET ?
                """;
            case SUMMARY -> throw new IllegalArgumentException("Summary is not paginated");
        };
        return jdbc.query(sql, (row, index) -> new Entry(row.getObject(1, UUID.class), row.getString(2),
            row.getString(3), row.getString(4), row.getObject(5, OffsetDateTime.class).toInstant(),
            row.getObject(6, Long.class)), limit, offset);
    }

    @Override
    public void audit(UUID actorId, Section section, Integer page) {
        jdbc.update("INSERT INTO administration.dashboard_access (actor_user_id, section, page) VALUES (?, ?, ?)",
            actorId, section.name(), page);
    }
}
