package com.trietng.scheduler.integration;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GistExclusionIT extends AbstractPostgresIT {

    private static final String INSERT_APPOINTMENT_SQL = """
            INSERT INTO appointments (
                dealership_id,
                customer_id,
                vehicle_id,
                service_type_id,
                service_bay_id,
                technician_id,
                start_time,
                end_time,
                status
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    @Test
    void rejectsOverlappingConfirmedAppointmentsOnBayTechnicianAndVehicle() {
        Long lonId = dealershipId("LON-CENTRAL");
        Long oilChangeId = serviceTypeId("OIL_CHANGE");
        Long bay1Id = bayId("LON-CENTRAL", "BAY-1");
        Long bay2Id = bayId("LON-CENTRAL", "BAY-2");
        Long tech1Id = technicianId("TECH-LON-01");
        Long tech2Id = technicianId("TECH-LON-02");
        Long customer1Id = customerId(SEEDED_EMAIL_OLIVER);
        Long customer2Id = customerId(SEEDED_EMAIL_SOPHIA);
        Long vehicle1Id = vehicleId(SEEDED_VIN_GOLF);
        Long vehicle2Id = vehicleId(SEEDED_VIN_TESLA);

        Instant start = nextWeekdaySlotUtc(10, 0);
        Instant end = start.plus(60, ChronoUnit.MINUTES);
        Instant overlapStart = start.plus(30, ChronoUnit.MINUTES);
        Instant overlapEnd = overlapStart.plus(60, ChronoUnit.MINUTES);

        // Baseline confirmed row
        insertAppointment(lonId, customer1Id, vehicle1Id, oilChangeId, bay1Id, tech1Id, start, end, "CONFIRMED");

        // 1. Same service_bay_id, different technician & vehicle
        assertExclusionViolation(
                lonId, customer2Id, vehicle2Id, oilChangeId, bay1Id, tech2Id, overlapStart, overlapEnd,
                "excl_appointments_bay_overlap");

        // 2. Same technician_id, different bay & vehicle
        assertExclusionViolation(
                lonId, customer2Id, vehicle2Id, oilChangeId, bay2Id, tech1Id, overlapStart, overlapEnd,
                "excl_appointments_technician_overlap");

        // 3. Same vehicle_id, different bay & technician
        assertExclusionViolation(
                lonId, customer1Id, vehicle1Id, oilChangeId, bay2Id, tech2Id, overlapStart, overlapEnd,
                "excl_appointments_vehicle_overlap");
    }

    @Test
    void allowsAdjacentHalfOpenIntervalsAndOverlappingCancelledRows() {
        Long lonId = dealershipId("LON-CENTRAL");
        Long oilChangeId = serviceTypeId("OIL_CHANGE");
        Long bay1Id = bayId("LON-CENTRAL", "BAY-1");
        Long tech1Id = technicianId("TECH-LON-01");
        Long customer1Id = customerId(SEEDED_EMAIL_OLIVER);
        Long vehicle1Id = vehicleId(SEEDED_VIN_GOLF);

        Instant slot1Start = nextWeekdaySlotUtc(10, 0);
        Instant slot1End = slot1Start.plus(60, ChronoUnit.MINUTES);
        Instant slot2End = slot1End.plus(60, ChronoUnit.MINUTES);
        Instant overlapStart = slot1Start.plus(30, ChronoUnit.MINUTES);
        Instant overlapEnd = overlapStart.plus(60, ChronoUnit.MINUTES);

        // Baseline [10:00, 11:00) CONFIRMED
        insertAppointment(
                lonId, customer1Id, vehicle1Id, oilChangeId, bay1Id, tech1Id, slot1Start, slot1End, "CONFIRMED");

        // Adjacent [11:00, 12:00) CONFIRMED on exact same bay, technician, and vehicle
        assertThatCode(() -> insertAppointment(
                lonId, customer1Id, vehicle1Id, oilChangeId, bay1Id, tech1Id, slot1End, slot2End, "CONFIRMED"))
                .doesNotThrowAnyException();

        // Overlapping [10:30, 11:30) CANCELLED on exact same bay, technician, and vehicle
        assertThatCode(() -> insertAppointment(
                lonId, customer1Id, vehicle1Id, oilChangeId, bay1Id, tech1Id, overlapStart, overlapEnd, "CANCELLED"))
                .doesNotThrowAnyException();

        Integer totalCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM appointments", Integer.class);
        assertThat(totalCount).isEqualTo(3);
    }

    private void assertExclusionViolation(
            Long dealershipId,
            Long customerId,
            Long vehicleId,
            Long serviceTypeId,
            Long bayId,
            Long technicianId,
            Instant start,
            Instant end,
            String expectedConstraintName) {
        assertThatThrownBy(() -> insertAppointment(
                dealershipId, customerId, vehicleId, serviceTypeId, bayId, technicianId, start, end, "CONFIRMED"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> {
                    Throwable root = rootCause(ex);
                    assertThat(root).isInstanceOf(SQLException.class);
                    SQLException sqlEx = (SQLException) root;
                    assertThat(sqlEx.getSQLState()).isEqualTo("23P01");
                    assertThat(sqlEx.getMessage()).contains(expectedConstraintName);
                });
    }

    private void insertAppointment(
            Long dealershipId,
            Long customerId,
            Long vehicleId,
            Long serviceTypeId,
            Long bayId,
            Long technicianId,
            Instant start,
            Instant end,
            String status) {
        jdbcTemplate.update(
                INSERT_APPOINTMENT_SQL,
                dealershipId,
                customerId,
                vehicleId,
                serviceTypeId,
                bayId,
                technicianId,
                Timestamp.from(start),
                Timestamp.from(end),
                status);
    }

    private static Throwable rootCause(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current;
    }
}
