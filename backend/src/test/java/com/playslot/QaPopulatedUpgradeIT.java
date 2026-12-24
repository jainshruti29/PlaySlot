package com.playslot;

import java.time.Duration;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class QaPopulatedUpgradeIT {
    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer(
        DockerImageName.parse("postgis/postgis:17-3.5").asCompatibleSubstituteFor("postgres"))
        .withStartupTimeout(Duration.ofMinutes(3));

    @Test
    void upgradesVersion37WithoutLosingPersistedCatalogData() {
        var dataSource = new DriverManagerDataSource(
            DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        var jdbc = new JdbcTemplate(dataSource);
        var prior = Flyway.configure().dataSource(dataSource).defaultSchema("flyway")
            .target("37").load();
        prior.migrate();
        jdbc.update("UPDATE catalog.sports SET name = ? WHERE code = 'tennis'", "QA Tennis");
        var row = jdbc.queryForMap("SELECT id, name, enabled FROM catalog.sports WHERE code = 'tennis'");

        var current = Flyway.configure().dataSource(dataSource).defaultSchema("flyway").load();
        assertThat(current.migrate().migrationsExecuted).isEqualTo(1);
        current.validate();

        assertThat(current.info().current().getVersion().getVersion()).isEqualTo("38");
        assertThat(jdbc.queryForMap("SELECT id, name, enabled FROM catalog.sports WHERE code = 'tennis'"))
            .isEqualTo(row);
        assertThat(jdbc.queryForObject(
            "SELECT to_regclass('administration.support_cases')::text", String.class))
            .isEqualTo("administration.support_cases");
    }
}
