package com.playslot.administration.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.playslot.administration.application.port.in.SupportCases.Case;
import com.playslot.administration.application.port.in.SupportCases.Category;
import com.playslot.administration.application.port.in.SupportCases.Create;
import com.playslot.administration.application.port.in.SupportCases.Entry;
import com.playslot.administration.application.port.in.SupportCases.Status;
import com.playslot.administration.application.port.out.SupportCaseStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class PostgresSupportCases implements SupportCaseStore {
    private final JdbcTemplate jdbc;

    PostgresSupportCases(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public boolean canCreate(UUID customer, Create input) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS (
                SELECT 1 FROM booking.bookings b LEFT JOIN payment.payment_orders p ON p.booking_id = b.id
                WHERE b.id = ? AND b.customer_user_id = ? AND (?::uuid IS NULL OR p.id = ?)
            )
            """, Boolean.class, input.bookingId(), customer, input.paymentId(), input.paymentId()));
    }

    @Override
    public Optional<Case> insert(UUID id, Create input, String key) {
        return jdbc.query("""
            INSERT INTO administration.support_cases (id, booking_id, payment_id, category, subject, description, request_key)
            VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT (booking_id, request_key) DO NOTHING RETURNING *
            """, PostgresSupportCases::read, id, input.bookingId(), input.paymentId(), input.category().name(),
            input.subject(), input.description(), key).stream().findFirst();
    }

    @Override
    public Optional<Case> byKey(UUID booking, String key) {
        return jdbc.query("SELECT * FROM administration.support_cases WHERE booking_id = ? AND request_key = ?",
            PostgresSupportCases::read, booking, key).stream().findFirst();
    }

    @Override
    public List<Case> list(UUID customer, int offset, int limit) {
        if (customer == null) {
            return jdbc.query("""
                SELECT * FROM administration.support_cases ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?
                """, PostgresSupportCases::read, limit, offset);
        }
        return jdbc.query("""
            SELECT c.* FROM administration.support_cases c JOIN booking.bookings b ON b.id = c.booking_id
            WHERE b.customer_user_id = ? ORDER BY c.created_at DESC, c.id DESC LIMIT ? OFFSET ?
            """, PostgresSupportCases::read, customer, limit, offset);
    }

    @Override
    public Optional<Case> find(UUID id, UUID customer, boolean lock) {
        return jdbc.query("""
            SELECT c.* FROM administration.support_cases c JOIN booking.bookings b ON b.id = c.booking_id
            WHERE c.id = ? AND (?::uuid IS NULL OR b.customer_user_id = ?)
            """ + (lock ? " FOR UPDATE OF c" : ""), PostgresSupportCases::read, id, customer, customer)
            .stream().findFirst();
    }

    @Override
    public List<Entry> history(UUID id, boolean showActor, int offset, int limit) {
        return jdbc.query("""
            SELECT id, CASE WHEN ? THEN actor_id END, actor_role, event_type, previous_status, new_status, message, recorded_at
            FROM administration.support_case_history WHERE case_id = ? ORDER BY id DESC LIMIT ? OFFSET ?
            """, (row, index) -> new Entry(row.getLong(1), row.getObject(2, UUID.class), row.getString(3),
                row.getString(4), row.getString(5), row.getString(6), row.getString(7),
                row.getObject(8, OffsetDateTime.class).toInstant()), showActor, id, limit, offset);
    }

    @Override
    public void audit(UUID id, UUID actor, String role, String event, Status previous, Status next) {
        jdbc.update("""
            INSERT INTO administration.support_case_history (case_id, actor_id, actor_role, event_type, previous_status, new_status)
            VALUES (?, ?, ?, ?, ?, ?)
            """, id, actor, role, event, previous == null ? null : previous.name(), next == null ? null : next.name());
    }

    @Override
    public boolean comment(UUID id, UUID actor, String role, String message, String key) {
        return jdbc.update("""
            INSERT INTO administration.support_case_history (case_id, actor_id, actor_role, event_type, message, request_key)
            VALUES (?, ?, ?, 'COMMENT_ADDED', ?, ?) ON CONFLICT (case_id, actor_id, request_key) DO NOTHING
            """, id, actor, role, message, key) == 1;
    }

    @Override
    public Optional<String> commentByKey(UUID id, UUID actor, String key) {
        return jdbc.queryForList("""
            SELECT message FROM administration.support_case_history WHERE case_id = ? AND actor_id = ? AND request_key = ?
            """, String.class, id, actor, key).stream().findFirst();
    }

    @Override
    public Case setStatus(UUID id, Status status) {
        return jdbc.queryForObject("""
            UPDATE administration.support_cases SET status = ?, version = version + 1,
                updated_at = greatest(updated_at, statement_timestamp()) WHERE id = ? RETURNING *
            """, PostgresSupportCases::read, status.name(), id);
    }

    private static Case read(ResultSet row, int index) throws SQLException {
        return new Case(row.getObject("id", UUID.class), row.getObject("booking_id", UUID.class),
            row.getObject("payment_id", UUID.class), Category.valueOf(row.getString("category")),
            row.getString("subject"), row.getString("description"), Status.valueOf(row.getString("status")),
            row.getLong("version"), row.getObject("created_at", OffsetDateTime.class).toInstant(),
            row.getObject("updated_at", OffsetDateTime.class).toInstant());
    }
}
