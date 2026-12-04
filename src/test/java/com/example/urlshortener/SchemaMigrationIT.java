package com.example.urlshortener;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Boots the app against real Postgres + Redis and checks that the Flyway migrations
 * apply and enforce the schema-level decisions (unique short code, hashed IP only).
 */
@SpringBootTest
@Testcontainers
class SchemaMigrationIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void migrationsCreateExpectedTables() {
        Integer tables = jdbc.queryForObject("""
                SELECT count(*) FROM information_schema.tables
                WHERE table_schema = 'public' AND table_name IN ('url_mapping', 'click_event')
                """, Integer.class);
        assertThat(tables).isEqualTo(2);
    }

    @Test
    void shortCodeIsUnique() {
        insertMapping("dupCode");
        assertThatThrownBy(() -> insertMapping("dupCode"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void expiresAtDefaultsToNull() {
        insertMapping("noExpry");
        Object expiresAt = jdbc.queryForObject(
                "SELECT expires_at FROM url_mapping WHERE short_code = 'noExpry'", Object.class);
        assertThat(expiresAt).isNull();
    }

    @Test
    void clickEventRejectsRawIp() {
        long id = insertMapping("ipCheck");
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO click_event (url_mapping_id, ip_hash) VALUES (?, ?)", id, "203.0.113.7"))
                .isInstanceOf(DataIntegrityViolationException.class);

        String hmacHex = "a".repeat(64);
        assertThat(jdbc.update(
                "INSERT INTO click_event (url_mapping_id, ip_hash) VALUES (?, ?)", id, hmacHex))
                .isEqualTo(1);
    }

    private long insertMapping(String code) {
        return jdbc.queryForObject(
                "INSERT INTO url_mapping (short_code, long_url) VALUES (?, 'https://example.com') RETURNING id",
                Long.class, code);
    }
}
