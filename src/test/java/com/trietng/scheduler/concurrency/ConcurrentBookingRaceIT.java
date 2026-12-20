package com.trietng.scheduler.concurrency;

import com.trietng.scheduler.api.dto.CreateAppointmentRequest;
import com.trietng.scheduler.integration.AbstractPostgresIT;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class ConcurrentBookingRaceIT extends AbstractPostgresIT {

    private static final int CONTENDER_COUNT = 20;

    @Test
    void allowsExactlyOneWinnerAcrossTwentyConcurrentVirtualThreadBookings() throws Exception {
        Long manNorthId = dealershipId("MAN-NORTH");
        Long evDiagId = serviceTypeId("EV_BATTERY_DIAG");
        Instant slotStart = nextWeekdaySlotUtc(10, 0);
        RestClient client = restClient();

        CountDownLatch readyLatch = new CountDownLatch(CONTENDER_COUNT);
        CountDownLatch startLatch = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>(CONTENDER_COUNT);

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < CONTENDER_COUNT; i++) {
                final int index = i;
                futures.add(executor.submit(() -> {
                    // Valid 17-char uppercase alphanumeric VIN excluding I, O, Q (13 + 4 = 17 chars)
                    String vin = String.format("1TESTEV202700%04d", index);
                    CreateAppointmentRequest request = new CreateAppointmentRequest(
                            manNorthId,
                            evDiagId,
                            slotStart,
                            null,
                            null,
                            new CreateAppointmentRequest.CustomerInput(
                                    "Race Driver " + index,
                                    "race-driver-" + index + "@example.com",
                                    String.format("+447700900%03d", index)),
                            new CreateAppointmentRequest.VehicleInput(
                                    vin,
                                    "Rivian",
                                    "R2",
                                    2026));

                    readyLatch.countDown();
                    boolean released = startLatch.await(15, TimeUnit.SECONDS);
                    if (!released) {
                        throw new IllegalStateException("Start latch timed out for contender " + index);
                    }

                    return client.post()
                            .uri("/api/v1/appointments")
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(request)
                            .exchange((req, res) -> res.getStatusCode().value());
                }));
            }

            assertThat(readyLatch.await(15, TimeUnit.SECONDS))
                    .as("All virtual threads should reach start barrier")
                    .isTrue();
            startLatch.countDown();

            List<Integer> statuses = new ArrayList<>(CONTENDER_COUNT);
            for (Future<Integer> future : futures) {
                statuses.add(future.get(30, TimeUnit.SECONDS));
            }

            long createdCount = statuses.stream().filter(code -> code == 201).count();
            long conflictCount = statuses.stream().filter(code -> code == 409).count();
            List<Integer> unexpected = statuses.stream()
                    .filter(code -> code != 201 && code != 409)
                    .toList();

            assertThat(unexpected)
                    .as("Expected zero 5xx or unexpected HTTP statuses, got: %s", statuses)
                    .isEmpty();
            assertThat(createdCount).isEqualTo(1);
            assertThat(conflictCount).isEqualTo(CONTENDER_COUNT - 1);
        }

        Integer confirmedCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM appointments WHERE status = 'CONFIRMED'",
                Integer.class);
        assertThat(confirmedCount).isEqualTo(1);
    }
}
