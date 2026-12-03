package com.playslot.availability.infrastructure;

import java.sql.SQLException;
import javax.sql.DataSource;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "playslot.slots.generation.enabled", havingValue = "true")
public class PostgresSlotGenerationLock {

    // Stable database-wide namespace and job ID across replicas.
    private static final int LOCK_NAMESPACE = 0x504C4159;
    private static final int JOB_ID = 1;
    private final DataSource dataSource;

    public PostgresSlotGenerationLock(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public boolean runIfAcquired(Runnable work) {
        // This connection is deliberately separate from Spring's per-court/day transactions.
        try (var connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                try (var statement = connection.prepareStatement("SELECT pg_try_advisory_xact_lock(?, ?)")) {
                    statement.setInt(1, LOCK_NAMESPACE);
                    statement.setInt(2, JOB_ID);
                    try (var result = statement.executeQuery()) {
                        if (!result.next() || !result.getBoolean(1)) {
                            return false;
                        }
                    }
                }
                work.run();
                return true;
            } finally {
                connection.rollback();
            }
        } catch (SQLException e) {
            throw new DataAccessResourceFailureException("Could not coordinate slot generation", e);
        }
    }
}
