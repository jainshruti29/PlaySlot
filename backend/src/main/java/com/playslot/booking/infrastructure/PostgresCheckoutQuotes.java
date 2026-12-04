package com.playslot.booking.infrastructure;

import java.util.Optional;
import java.util.UUID;

import com.playslot.booking.application.port.out.CheckoutQuotes;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

@Repository
class PostgresCheckoutQuotes implements CheckoutQuotes {

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    PostgresCheckoutQuotes(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public Optional<Snapshot> byKey(UUID customerId, String key) {
        return jdbc.query("SELECT snapshot FROM booking.checkout_quotes WHERE customer_id = ? AND operation_key = ?",
            (row, index) -> json.readValue(row.getString(1), Snapshot.class), customerId, key).stream().findFirst();
    }

    @Override
    public Optional<Snapshot> byId(UUID customerId, UUID quoteId) {
        return jdbc.query("SELECT snapshot FROM booking.checkout_quotes WHERE customer_id = ? AND id = ?",
            (row, index) -> json.readValue(row.getString(1), Snapshot.class), customerId, quoteId).stream().findFirst();
    }

    @Override
    public boolean insert(UUID customerId, String key, Snapshot snapshot) {
        return jdbc.update("""
            INSERT INTO booking.checkout_quotes (id, customer_id, operation_key, snapshot)
            VALUES (?, ?, ?, CAST(? AS jsonb))
            ON CONFLICT (customer_id, operation_key) DO NOTHING
            """, snapshot.quote().quoteId(), customerId, key, json.writeValueAsString(snapshot)) == 1;
    }
}
