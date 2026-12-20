package com.trietng.scheduler.integration;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.client.RestClient;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Objects;

/**
 * Base class for PostgreSQL 17 Testcontainers integration tests.
 * Reuses a single started container across all subclasses so Flyway migrations run once.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
public abstract class AbstractPostgresIT {

    protected static final String SEEDED_EMAIL_OLIVER = "oliver.grant@example.com";
    protected static final String SEEDED_EMAIL_SOPHIA = "sophia.martin@example.com";
    protected static final String SEEDED_VIN_GOLF = "WVWZZZ1KZAW123456";
    protected static final String SEEDED_VIN_TESLA = "5YJ3E1EA7LF987654";

    @ServiceConnection
    protected static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:17-alpine");

    static {
        POSTGRES.start();
    }

    @LocalServerPort
    protected int port;

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanAppointments() {
        jdbcTemplate.update("DELETE FROM appointments");
        jdbcTemplate.update(
                "DELETE FROM vehicles WHERE vin NOT IN (?, ?)",
                SEEDED_VIN_GOLF,
                SEEDED_VIN_TESLA);
        jdbcTemplate.update(
                "DELETE FROM customers WHERE email NOT IN (?, ?)",
                SEEDED_EMAIL_OLIVER,
                SEEDED_EMAIL_SOPHIA);
    }

    protected RestClient restClient() {
        return RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .build();
    }

    protected Long dealershipId(String code) {
        return requireSingleId(
                "SELECT id FROM dealerships WHERE code = ?",
                code);
    }

    protected Long serviceTypeId(String code) {
        return requireSingleId(
                "SELECT id FROM service_types WHERE code = ?",
                code);
    }

    protected Long bayId(String dealershipCode, String bayNumber) {
        return requireSingleId(
                """
                SELECT sb.id
                FROM service_bays sb
                JOIN dealerships d ON d.id = sb.dealership_id
                WHERE d.code = ? AND sb.bay_number = ?
                """,
                dealershipCode,
                bayNumber);
    }

    protected Long technicianId(String employeeCode) {
        return requireSingleId(
                "SELECT id FROM technicians WHERE employee_code = ?",
                employeeCode);
    }

    protected Long vehicleId(String vin) {
        return requireSingleId(
                "SELECT id FROM vehicles WHERE vin = ?",
                vin);
    }

    protected Long customerId(String email) {
        return requireSingleId(
                "SELECT id FROM customers WHERE email = ?",
                email);
    }

    /**
     * Returns a future weekday UTC date at least 7 days ahead.
     */
    protected LocalDate nextWeekdayDateUtc() {
        LocalDate date = LocalDate.now(ZoneOffset.UTC).plusDays(7);
        while (date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY) {
            date = date.plusDays(1);
        }
        return date;
    }

    /**
     * Returns a future weekday UTC instant (at least 7 days ahead).
     * {@code 10:00Z} stays safely inside {@code [08:30, 17:30]} Europe/London in both GMT and BST.
     */
    protected Instant nextWeekdaySlotUtc(int hour, int minute) {
        return nextWeekdayDateUtc().atTime(hour, minute).toInstant(ZoneOffset.UTC);
    }

    private Long requireSingleId(String sql, Object... args) {
        return Objects.requireNonNull(
                jdbcTemplate.queryForObject(sql, Long.class, args),
                "Expected seeded row for query: " + sql);
    }

    protected record HttpResult<T>(
            int statusCode,
            HttpHeaders headers,
            @Nullable MediaType contentType,
            @Nullable T body) {
    }
}
