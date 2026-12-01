package com.playslot;

import java.sql.DriverManager;
import java.sql.SQLException;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class FlywayMigrationIT {

    @DynamicPropertySource
    static void configureCleanDatabase(DynamicPropertyRegistry properties) throws SQLException {
        String url = requiredEnvironmentVariable("PLAYSLOT_CI_DATABASE_URL");
        String user = requiredEnvironmentVariable("PLAYSLOT_CI_DATABASE_USER");
        String password = requiredEnvironmentVariable("PLAYSLOT_CI_DATABASE_PASSWORD");

        try (var connection = DriverManager.getConnection(url, user, password);
             var statement = connection.createStatement();
             var result = statement.executeQuery("""
                 SELECT current_database() = 'playslot_ci'
                     AND NOT EXISTS (SELECT 1 FROM pg_extension WHERE extname <> 'plpgsql')
                     AND NOT EXISTS (
                         SELECT 1 FROM pg_namespace
                         WHERE left(nspname, 3) <> 'pg_'
                           AND nspname NOT IN ('public', 'information_schema')
                     )
                     AND NOT EXISTS (
                         SELECT 1 FROM pg_class c
                         JOIN pg_namespace n ON n.oid = c.relnamespace
                         WHERE n.nspname = 'public'
                     )
                 """)) {
            if (!result.next() || !result.getBoolean(1)) {
                throw new IllegalStateException("Migration verification requires a disposable, empty playslot_ci database.");
            }
        }

        properties.add("spring.datasource.url", () -> url);
        properties.add("spring.datasource.username", () -> user);
        properties.add("spring.datasource.password", () -> password);
    }

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void appliesMigrationsAndEnablesExtensionsOnCleanPostgresql() {
        assertThat(jdbc.queryForList("""
            SELECT version FROM flyway.flyway_schema_history
            WHERE success AND version IS NOT NULL ORDER BY installed_rank
            """, String.class)).startsWith("1", "2");
        assertThat(jdbc.queryForList("""
            SELECT extname FROM pg_extension WHERE extname IN ('postgis', 'btree_gist')
            """, String.class)).containsExactlyInAnyOrder("postgis", "btree_gist");
        assertThat(jdbc.queryForList("SELECT nspname FROM pg_namespace", String.class))
            .contains("identity", "venue", "catalog", "availability", "pricing", "booking", "payment");
        assertThat(jdbc.queryForObject(
            "SELECT public.ST_SRID(public.ST_SetSRID(public.ST_MakePoint(77.6, 13.0), 4326))",
            Integer.class
        )).isEqualTo(4326);
    }

    private static String requiredEnvironmentVariable(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Missing " + name + " for the migration verification profile.");
        }
        return value;
    }
}
