package com.playslot.catalog.infrastructure;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.playslot.catalog.application.port.in.SportsCatalog.Sport;
import com.playslot.catalog.application.port.out.SportStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
class PostgresSportStore implements SportStore {

    private static final RowMapper<Sport> SPORT = (row, index) -> new Sport(
        row.getObject("id", UUID.class), row.getString("code"), row.getString("name"), row.getBoolean("enabled"));

    private final JdbcTemplate jdbc;

    PostgresSportStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Sport> list() {
        return jdbc.query("SELECT id, code, name, enabled FROM catalog.sports ORDER BY code", SPORT);
    }

    @Override
    public Optional<Sport> find(UUID id) {
        return jdbc.query("SELECT id, code, name, enabled FROM catalog.sports WHERE id = ?", SPORT, id)
            .stream().findFirst();
    }

    @Override
    public Optional<Sport> insert(UUID id, String code, String name, Instant now) {
        var timestamp = now.atOffset(ZoneOffset.UTC);
        return jdbc.query("""
            INSERT INTO catalog.sports (id, code, name, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?) ON CONFLICT ON CONSTRAINT sports_code_unique DO NOTHING
            RETURNING id, code, name, enabled
            """, SPORT, id, code, name, timestamp, timestamp).stream().findFirst();
    }

    @Override
    public Optional<Sport> update(UUID id, String name, Boolean enabled, Instant now) {
        return jdbc.query("""
            UPDATE catalog.sports SET
                updated_at = CASE WHEN name IS DISTINCT FROM coalesce(?, name)
                    OR enabled IS DISTINCT FROM coalesce(?, enabled) THEN greatest(updated_at, ?) ELSE updated_at END,
                name = coalesce(?, name),
                enabled = coalesce(?, enabled)
            WHERE id = ? RETURNING id, code, name, enabled
            """, SPORT, name, enabled, now.atOffset(ZoneOffset.UTC), name, enabled, id).stream().findFirst();
    }
}
