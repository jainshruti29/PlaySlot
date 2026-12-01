package com.playslot.booking.infrastructure;

import java.util.List;
import java.util.UUID;

import com.playslot.booking.application.port.in.CourtInventoryGates;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(propagation = Propagation.MANDATORY)
class PostgresCourtInventoryGates implements CourtInventoryGates {

    private final JdbcTemplate jdbc;

    PostgresCourtInventoryGates(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void register(UUID courtId) {
        jdbc.update("INSERT INTO booking.court_inventory_gates (court_id, created_at) VALUES (?, now())", courtId);
    }

    @Override
    public void lock(List<UUID> courtIds) {
        for (UUID id : courtIds.stream().sorted().toList()) {
            jdbc.queryForObject("SELECT court_id FROM booking.court_inventory_gates WHERE court_id = ? FOR UPDATE",
                UUID.class, id);
        }
    }
}
