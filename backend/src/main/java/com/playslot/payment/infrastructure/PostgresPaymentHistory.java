package com.playslot.payment.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.playslot.payment.application.port.in.ReadPaymentHistory.Cursor;
import com.playslot.payment.application.port.in.ReadPaymentHistory.Entry;
import com.playslot.payment.application.port.in.ReadPaymentHistory.Receipt;
import com.playslot.payment.application.port.in.ReadPaymentHistory.Summary;
import com.playslot.payment.application.port.out.PaymentHistoryStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class PostgresPaymentHistory implements PaymentHistoryStore {
    private static final String SELECT_RECEIPT = """
        SELECT o.id AS payment_id, o.booking_id, o.status, o.amount_paise, o.currency, o.created_at,
            a.id AS receipt_id, a.captured_paise, a.verified_at, x.applied_at,
            coalesce(r.refunded_paise, 0) AS refunded_paise
        FROM selected_orders o
        LEFT JOIN booking.capture_applications x ON x.booking_id = o.booking_id
            AND o.booking_status IN ('CONFIRMED', 'COMPLETED', 'CANCELLED')
        LEFT JOIN payment.payment_attempts a ON a.id = x.payment_attempt_id AND a.order_id = o.id
            AND a.status = 'CAPTURED' AND a.verified_at IS NOT NULL
            AND a.captured_paise = o.amount_paise AND a.currency = o.currency
        LEFT JOIN LATERAL (
            SELECT sum(amount_paise) AS refunded_paise FROM payment.refunds
            WHERE payment_attempt_id = a.id AND status = 'SUCCEEDED'
        ) r ON a.id IS NOT NULL
        ORDER BY o.created_at DESC, o.id DESC
        """;

    private static final String SELECT_ORDERS = """
        WITH selected_orders AS MATERIALIZED (
            SELECT o.id, o.booking_id, o.status, o.amount_paise, o.currency, o.created_at, b.status AS booking_status
            FROM payment.payment_orders o JOIN booking.bookings b ON b.id = o.booking_id
            WHERE
        """;

    private final NamedParameterJdbcTemplate jdbc;

    PostgresPaymentHistory(JdbcTemplate jdbc) {
        this.jdbc = new NamedParameterJdbcTemplate(jdbc);
    }

    @Override
    public Instant databaseTime() {
        return jdbc.getJdbcOperations().queryForObject("SELECT statement_timestamp()", OffsetDateTime.class).toInstant();
    }

    @Override
    public List<Entry> customerHistory(UUID customerId, Cursor cursor, Instant asOf, int limit) {
        return history("b.customer_user_id = :customer AND ", new MapSqlParameterSource("customer", customerId),
            cursor, asOf, limit);
    }

    @Override
    public List<Entry> administratorHistory(Cursor cursor, Instant asOf, int limit) {
        return history("", new MapSqlParameterSource(), cursor, asOf, limit);
    }

    private List<Entry> history(String scope, MapSqlParameterSource parameters, Cursor cursor, Instant asOf, int limit) {
        parameters.addValue("asOf", asOf.atOffset(ZoneOffset.UTC)).addValue("limit", limit);
        String before = "";
        if (cursor != null) {
            parameters.addValue("beforeTime", cursor.createdAt().atOffset(ZoneOffset.UTC))
                .addValue("beforeId", cursor.paymentId());
            before = " AND (o.created_at, o.id) < (:beforeTime, :beforeId)";
        }
        String sql = SELECT_ORDERS + scope + "o.created_at <= :asOf" + before
            + " ORDER BY o.created_at DESC, o.id DESC LIMIT :limit) " + SELECT_RECEIPT;
        return jdbc.query(sql, parameters, PostgresPaymentHistory::entry);
    }

    @Override
    public Optional<Entry> customerBookingPayment(UUID customerId, UUID bookingId) {
        String sql = SELECT_ORDERS + "o.booking_id = :booking AND b.customer_user_id = :customer) " + SELECT_RECEIPT;
        var parameters = new MapSqlParameterSource("customer", customerId).addValue("booking", bookingId);
        return jdbc.query(sql, parameters, PostgresPaymentHistory::entry).stream().findFirst();
    }

    private static Entry entry(ResultSet row, int index) throws SQLException {
        UUID paymentId = row.getObject("payment_id", UUID.class);
        UUID bookingId = row.getObject("booking_id", UUID.class);
        String currency = row.getString("currency");
        UUID receiptId = row.getObject("receipt_id", UUID.class);
        Receipt receipt = null;
        if (receiptId != null) {
            long captured = row.getLong("captured_paise");
            long refunded = row.getLong("refunded_paise");
            var summary = new Summary(captured, refunded, captured - refunded, currency, instant(row, "verified_at"));
            receipt = new Receipt(receiptId, bookingId, paymentId, instant(row, "applied_at"), summary);
        }
        return new Entry(paymentId, bookingId, row.getString("status"), row.getLong("amount_paise"), currency,
            instant(row, "created_at"), receipt);
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        return row.getObject(column, OffsetDateTime.class).toInstant();
    }
}
