package com.playslot.notification.infrastructure;

import java.util.UUID;

import com.playslot.notification.application.port.in.DispatchVenueDecisionEmails;
import com.playslot.notification.application.port.in.QueueVenueDecisionEmail;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
class VenueDecisionEmailOutbox implements QueueVenueDecisionEmail, DispatchVenueDecisionEmails {
    private static final Logger LOG = LoggerFactory.getLogger(VenueDecisionEmailOutbox.class);
    private static final int MAX_ATTEMPTS = 5;
    private final JdbcTemplate jdbc;
    private final JavaMailSender mail;
    private final String from;

    VenueDecisionEmailOutbox(JdbcTemplate jdbc, JavaMailSender mail, @Value("${playslot.mail.from}") String from) {
        this.jdbc = jdbc;
        this.mail = mail;
        this.from = from;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void queue(long decisionId, UUID venueId) {
        jdbc.update("""
            INSERT INTO notification.venue_decision_email (decision_id, recipient_id)
            SELECT a.id, m.user_id FROM venue.onboarding_audit a
            JOIN venue.venue_memberships m ON m.venue_id = a.venue_id
            WHERE a.id = ? AND a.venue_id = ? AND m.venue_role = 'OWNER' AND m.revoked_at IS NULL
            ON CONFLICT DO NOTHING
            """, decisionId, venueId);
    }

    @Override
    public void dispatchOne() {
        var token = UUID.randomUUID();
        jdbc.query("""
            WITH due AS (
                SELECT decision_id, recipient_id FROM notification.venue_decision_email
                WHERE status = 'PENDING' AND next_attempt_at <= clock_timestamp()
                ORDER BY next_attempt_at, decision_id, recipient_id LIMIT 1 FOR UPDATE SKIP LOCKED
            ), claimed AS (
                UPDATE notification.venue_decision_email q
                SET attempts = q.attempts + 1, lease_token = ?, next_attempt_at = clock_timestamp() + interval '1 minute'
                FROM due WHERE q.decision_id = due.decision_id AND q.recipient_id = due.recipient_id
                RETURNING q.decision_id, q.recipient_id, q.attempts
            )
            SELECT c.decision_id, c.recipient_id, c.attempts, u.email_normalized,
                a.action, a.reason_code, a.venue_id
            FROM claimed c JOIN venue.onboarding_audit a ON a.id = c.decision_id
            LEFT JOIN venue.venue_memberships m ON m.venue_id = a.venue_id AND m.user_id = c.recipient_id
                AND m.venue_role = 'OWNER' AND m.revoked_at IS NULL
            LEFT JOIN identity.users u ON u.id = m.user_id AND u.status = 'ACTIVE'
            """, (row, index) -> new Delivery(row.getLong(1), row.getObject(2, UUID.class), row.getInt(3),
                row.getString(4), row.getString(5), row.getString(6), row.getObject(7, UUID.class)), token)
            .stream().findFirst().ifPresent(delivery -> deliver(delivery, token));
    }

    private void deliver(Delivery delivery, UUID token) {
        if (delivery.email() == null) {
            finish(delivery, token, "SKIPPED");
            return;
        }
        if (delivery.attempts() > MAX_ATTEMPTS) {
            finish(delivery, token, "FAILED");
            return;
        }
        var message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(delivery.email());
        message.setSubject("PlaySlot venue review decision");
        message.setText("A venue review decision was recorded in PlaySlot.\n\nVenue reference: " + delivery.venue()
            + "\nDecision: " + delivery.action() + "\nReason code: " + delivery.reason()
            + "\n\nSign in to PlaySlot to view the current venue status.");
        try {
            mail.send(message);
            finish(delivery, token, "SENT");
        } catch (MailException failure) {
            finish(delivery, token, delivery.attempts() >= MAX_ATTEMPTS ? "FAILED" : "PENDING");
            LOG.warn("Venue decision mail delivery failed decisionId={} attempt={}",
                delivery.decisionId(), delivery.attempts());
        }
    }

    private void finish(Delivery delivery, UUID token, String state) {
        jdbc.update("""
            UPDATE notification.venue_decision_email SET status = ?, lease_token = NULL,
                delivered_at = CASE WHEN ? = 'SENT' THEN clock_timestamp() ELSE NULL END,
                next_attempt_at = clock_timestamp() + interval '1 minute' * attempts
            WHERE decision_id = ? AND recipient_id = ? AND lease_token = ?
            """, state, state, delivery.decisionId(), delivery.recipient(), token);
    }

    private record Delivery(long decisionId, UUID recipient, int attempts, String email, String action, String reason,
                            UUID venue) {}
}
