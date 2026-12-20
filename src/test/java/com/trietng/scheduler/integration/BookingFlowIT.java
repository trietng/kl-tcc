package com.trietng.scheduler.integration;

import com.trietng.scheduler.api.dto.AppointmentResponse;
import com.trietng.scheduler.api.dto.AvailabilityResponse;
import com.trietng.scheduler.api.dto.CreateAppointmentRequest;
import com.trietng.scheduler.api.dto.DealershipResponse;
import com.trietng.scheduler.api.dto.ServiceTypeResponse;
import com.trietng.scheduler.domain.AppointmentStatus;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.client.RestClient;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BookingFlowIT extends AbstractPostgresIT {

    @Test
    void completesEndToEndDiscoveryBookingConflictCancellationAndRebookingFlow() {
        RestClient client = restClient();

        // 1. Reference data discovery
        List<DealershipResponse> dealerships = client.get()
                .uri("/api/v1/dealerships")
                .retrieve()
                .body(new ParameterizedTypeReference<>() {
                });
        assertThat(dealerships)
                .extracting(DealershipResponse::code)
                .contains("LON-CENTRAL", "MAN-NORTH");

        List<ServiceTypeResponse> serviceTypes = client.get()
                .uri("/api/v1/service-types")
                .retrieve()
                .body(new ParameterizedTypeReference<>() {
                });
        assertThat(serviceTypes)
                .extracting(ServiceTypeResponse::code)
                .contains("OIL_CHANGE", "BRAKE_SERVICE", "EV_BATTERY_DIAG", "ANNUAL_MOT");

        Long manNorthId = dealershipId("MAN-NORTH");
        Long evDiagId = serviceTypeId("EV_BATTERY_DIAG");
        LocalDate targetDate = nextWeekdayDateUtc();
        Instant slotStart = targetDate.atTime(10, 0).toInstant(java.time.ZoneOffset.UTC);

        // 2. Availability lookup shows 1 EV bay and 1 EV technician at MAN-NORTH
        AvailabilityResponse availability = client.get()
                .uri(uriBuilder -> uriBuilder
                        .path("/api/v1/dealerships/{id}/availability")
                        .queryParam("serviceTypeId", evDiagId)
                        .queryParam("date", targetDate)
                        .build(manNorthId))
                .retrieve()
                .body(AvailabilityResponse.class);
        assertThat(availability).isNotNull();
        assertThat(availability.slots())
                .anySatisfy(slot -> {
                    assertThat(slot.startTime()).isEqualTo(slotStart);
                    assertThat(slot.bookable()).isTrue();
                    assertThat(slot.availableBayCount()).isEqualTo(1);
                    assertThat(slot.availableTechnicianCount()).isEqualTo(1);
                });

        // 3. First vehicle books EV_BATTERY_DIAG at MAN-NORTH -> 201 Created, ETag: "0"
        CreateAppointmentRequest firstRequest = new CreateAppointmentRequest(
                manNorthId,
                evDiagId,
                slotStart,
                customerId(SEEDED_EMAIL_OLIVER),
                vehicleId(SEEDED_VIN_GOLF),
                null,
                null);
        HttpResult<AppointmentResponse> firstBooking = client.post()
                .uri("/api/v1/appointments")
                .contentType(MediaType.APPLICATION_JSON)
                .body(firstRequest)
                .exchange((req, res) -> new HttpResult<>(
                        res.getStatusCode().value(),
                        res.getHeaders(),
                        res.getHeaders().getContentType(),
                        res.bodyTo(AppointmentResponse.class)));

        assertThat(firstBooking.statusCode()).isEqualTo(201);
        assertThat(firstBooking.body()).isNotNull();
        Long firstAppointmentId = firstBooking.body().id();
        assertThat(firstBooking.headers().getFirst(HttpHeaders.LOCATION))
                .isEqualTo("/api/v1/appointments/" + firstAppointmentId);
        assertThat(firstBooking.headers().getFirst(HttpHeaders.ETAG)).isEqualTo("\"0\"");
        assertThat(firstBooking.body().status()).isEqualTo(AppointmentStatus.CONFIRMED);

        // 4. Second distinct vehicle tries the exact same scarce slot -> 409 Conflict
        CreateAppointmentRequest secondRequest = new CreateAppointmentRequest(
                manNorthId,
                evDiagId,
                slotStart,
                customerId(SEEDED_EMAIL_SOPHIA),
                vehicleId(SEEDED_VIN_TESLA),
                null,
                null);
        HttpResult<ProblemDetail> conflict = client.post()
                .uri("/api/v1/appointments")
                .contentType(MediaType.APPLICATION_JSON)
                .body(secondRequest)
                .exchange((req, res) -> new HttpResult<>(
                        res.getStatusCode().value(),
                        res.getHeaders(),
                        res.getHeaders().getContentType(),
                        res.bodyTo(ProblemDetail.class)));

        assertThat(conflict.statusCode()).isEqualTo(409);
        assertThat(conflict.contentType()).isNotNull();
        assertThat(conflict.contentType().isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).isTrue();
        assertThat(conflict.body()).isNotNull();
        assertThat(conflict.body().getProperties())
                .containsEntry("errorCode", "NO_COMPATIBLE_BAY_AVAILABLE");

        // 5. Cancel first booking with If-Match: "0" -> 200 OK, ETag: "1", CANCELLED
        HttpResult<AppointmentResponse> cancelled = client.post()
                .uri("/api/v1/appointments/{id}/cancel", firstAppointmentId)
                .header(HttpHeaders.IF_MATCH, "\"0\"")
                .exchange((req, res) -> new HttpResult<>(
                        res.getStatusCode().value(),
                        res.getHeaders(),
                        res.getHeaders().getContentType(),
                        res.bodyTo(AppointmentResponse.class)));

        assertThat(cancelled.statusCode()).isEqualTo(200);
        assertThat(cancelled.headers().getFirst(HttpHeaders.ETAG)).isEqualTo("\"1\"");
        assertThat(cancelled.body()).isNotNull();
        assertThat(cancelled.body().status()).isEqualTo(AppointmentStatus.CANCELLED);

        // 6. Re-book the freed slot with the second vehicle -> 201 Created
        HttpResult<AppointmentResponse> rebooked = client.post()
                .uri("/api/v1/appointments")
                .contentType(MediaType.APPLICATION_JSON)
                .body(secondRequest)
                .exchange((req, res) -> new HttpResult<>(
                        res.getStatusCode().value(),
                        res.getHeaders(),
                        res.getHeaders().getContentType(),
                        res.bodyTo(AppointmentResponse.class)));

        assertThat(rebooked.statusCode()).isEqualTo(201);
        assertThat(rebooked.headers().getFirst(HttpHeaders.ETAG)).isEqualTo("\"0\"");
        assertThat(rebooked.body()).isNotNull();
        assertThat(rebooked.body().status()).isEqualTo(AppointmentStatus.CONFIRMED);
        assertThat(rebooked.body().vehicleId()).isEqualTo(vehicleId(SEEDED_VIN_TESLA));
    }
}
