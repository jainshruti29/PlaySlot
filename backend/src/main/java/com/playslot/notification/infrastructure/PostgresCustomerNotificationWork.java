package com.playslot.notification.infrastructure;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import com.playslot.notification.application.port.out.CustomerNotificationWork;
import com.playslot.notification.application.port.out.NotificationChannel.Channel;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class PostgresCustomerNotificationWork implements CustomerNotificationWork {
    private final JdbcTemplate jdbc;

    PostgresCustomerNotificationWork(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Delivery> claimNext() {
        UUID lease = UUID.randomUUID();
        return jdbc.query("""
            WITH due AS (
                SELECT id FROM notification.customer_deliveries
                WHERE status = 'PENDING' AND next_attempt_at <= statement_timestamp()
                ORDER BY next_attempt_at, id LIMIT 1 FOR UPDATE SKIP LOCKED
            ), claimed AS (
                UPDATE notification.customer_deliveries d
                SET attempts = d.attempts + 1, lease_token = ?, next_attempt_at = statement_timestamp() + interval '3 minutes'
                FROM due WHERE d.id = due.id
                RETURNING d.*
            )
            SELECT d.id, d.attempts, d.channel, d.template,
                CASE WHEN u.status <> 'ACTIVE'
                          OR (d.template = 'BOOKING_CONFIRMATION' AND b.status NOT IN ('CONFIRMED', 'COMPLETED'))
                     THEN NULL WHEN d.channel = 'EMAIL' THEN u.email_normalized ELSE d.sms_destination END,
                b.id, v.name, b.starts_at, v.time_zone, r.amount_paise, r.currency
            FROM claimed d JOIN identity.users u ON u.id = d.recipient_id
            LEFT JOIN booking.bookings b ON b.id = d.booking_id
            LEFT JOIN catalog.courts c ON c.id = b.court_id
            LEFT JOIN catalog.venues v ON v.id = c.venue_id
            LEFT JOIN payment.refunds r ON r.id = d.refund_id
            """, (row, index) -> {
                var startsAt = row.getObject(8, OffsetDateTime.class);
                return new Delivery(row.getObject(1, UUID.class), lease, row.getInt(2),
                    Channel.valueOf(row.getString(3)), Template.valueOf(row.getString(4)), row.getString(5),
                    row.getObject(6, UUID.class), row.getString(7), startsAt == null ? null : startsAt.toInstant(),
                    row.getString(9), row.getObject(10, Long.class), row.getString(11));
            }, lease).stream().findFirst();
    }

    @Override
    public boolean finish(Delivery delivery, Outcome outcome) {
        return jdbc.update("""
            UPDATE notification.customer_deliveries
            SET status = ?, finished_at = CASE WHEN ? = 'PENDING' THEN NULL ELSE statement_timestamp() END,
                lease_token = NULL,
                next_attempt_at = CASE WHEN ? = 'PENDING'
                    THEN statement_timestamp() + interval '1 minute' * power(2, least(attempts - 1, 4))
                    ELSE next_attempt_at END
            WHERE id = ? AND lease_token = ? AND status = 'PENDING'
            """, outcome.name(), outcome.name(), outcome.name(), delivery.id(), delivery.lease()) == 1;
    }
}
