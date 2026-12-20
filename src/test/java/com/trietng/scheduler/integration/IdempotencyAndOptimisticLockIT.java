package com.trietng.scheduler.integration;

import com.trietng.scheduler.api.dto.AppointmentResponse;
import com.trietng.scheduler.api.dto.CreateAppointmentRequest;
import com.trietng.scheduler.domain.Appointment;
import com.trietng.scheduler.repository.AppointmentRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IdempotencyAndOptimisticLockIT extends AbstractPostgresIT {

    @Autowired
    private AppointmentRepository appointmentRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Test
    void replaysIdempotentCreationAndRejectsPayloadMismatch() {
        RestClient client = restClient();
        Instant slotStart = nextWeekdaySlotUtc(10, 0);
        String idempotencyKey = "idem-it-key-001";

        CreateAppointmentRequest request = new CreateAppointmentRequest(
                dealershipId("LON-CENTRAL"),
                serviceTypeId("OIL_CHANGE"),
                slotStart,
                customerId(SEEDED_EMAIL_OLIVER),
                vehicleId(SEEDED_VIN_GOLF),
                null,
                null);

        HttpResult<AppointmentResponse> first = postAppointment(client, request, idempotencyKey, AppointmentResponse.class);
        assertThat(first.statusCode()).isEqualTo(201);
        assertThat(first.body()).isNotNull();

        HttpResult<AppointmentResponse> replay = postAppointment(client, request, idempotencyKey, AppointmentResponse.class);
        assertThat(replay.statusCode()).isEqualTo(201);
        assertThat(replay.body()).isNotNull();
        assertThat(replay.body().id()).isEqualTo(first.body().id());

        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM appointments", Integer.class);
        assertThat(count).isEqualTo(1);

        CreateAppointmentRequest mismatched = new CreateAppointmentRequest(
                dealershipId("LON-CENTRAL"),
                serviceTypeId("OIL_CHANGE"),
                slotStart.plus(1, ChronoUnit.HOURS),
                customerId(SEEDED_EMAIL_OLIVER),
                vehicleId(SEEDED_VIN_GOLF),
                null,
                null);
        HttpResult<ProblemDetail> mismatch = postAppointment(client, mismatched, idempotencyKey, ProblemDetail.class);
        assertThat(mismatch.statusCode()).isEqualTo(422);
        assertThat(mismatch.contentType()).isNotNull();
        assertThat(mismatch.contentType().isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).isTrue();
        assertThat(mismatch.body()).isNotNull();
        assertThat(mismatch.body().getProperties())
                .containsEntry("errorCode", "IDEMPOTENCY_KEY_PAYLOAD_MISMATCH");
    }

    @Test
    void rejectsStaleIfMatchAndDoubleCancel() {
        RestClient client = restClient();
        CreateAppointmentRequest request = new CreateAppointmentRequest(
                dealershipId("LON-CENTRAL"),
                serviceTypeId("OIL_CHANGE"),
                nextWeekdaySlotUtc(11, 0),
                customerId(SEEDED_EMAIL_OLIVER),
                vehicleId(SEEDED_VIN_GOLF),
                null,
                null);

        HttpResult<AppointmentResponse> created = postAppointment(client, request, null, AppointmentResponse.class);
        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(created.body()).isNotNull();
        Long id = created.body().id();

        HttpResult<ProblemDetail> staleCancel = client.post()
                .uri("/api/v1/appointments/{id}/cancel", id)
                .header(HttpHeaders.IF_MATCH, "\"99\"")
                .exchange((req, res) -> new HttpResult<>(
                        res.getStatusCode().value(),
                        res.getHeaders(),
                        res.getHeaders().getContentType(),
                        res.bodyTo(ProblemDetail.class)));
        assertThat(staleCancel.statusCode()).isEqualTo(412);
        assertThat(staleCancel.contentType()).isNotNull();
        assertThat(staleCancel.contentType().isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).isTrue();
        assertThat(staleCancel.body()).isNotNull();
        assertThat(staleCancel.body().getProperties()).containsEntry("errorCode", "ETAG_MISMATCH");

        HttpResult<AppointmentResponse> validCancel = client.post()
                .uri("/api/v1/appointments/{id}/cancel", id)
                .header(HttpHeaders.IF_MATCH, "\"0\"")
                .exchange((req, res) -> new HttpResult<>(
                        res.getStatusCode().value(),
                        res.getHeaders(),
                        res.getHeaders().getContentType(),
                        res.bodyTo(AppointmentResponse.class)));
        assertThat(validCancel.statusCode()).isEqualTo(200);
        assertThat(validCancel.headers().getFirst(HttpHeaders.ETAG)).isEqualTo("\"1\"");

        HttpResult<ProblemDetail> doubleCancel = client.post()
                .uri("/api/v1/appointments/{id}/cancel", id)
                .header(HttpHeaders.IF_MATCH, "\"1\"")
                .exchange((req, res) -> new HttpResult<>(
                        res.getStatusCode().value(),
                        res.getHeaders(),
                        res.getHeaders().getContentType(),
                        res.bodyTo(ProblemDetail.class)));
        assertThat(doubleCancel.statusCode()).isEqualTo(409);
        assertThat(doubleCancel.contentType()).isNotNull();
        assertThat(doubleCancel.contentType().isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).isTrue();
        assertThat(doubleCancel.body()).isNotNull();
        assertThat(doubleCancel.body().getProperties())
                .containsEntry("errorCode", "APPOINTMENT_ALREADY_CANCELLED");
    }

    @Test
    void enforcesJpaVersionOptimisticLockOnStaleUpdate() {
        RestClient client = restClient();
        CreateAppointmentRequest request = new CreateAppointmentRequest(
                dealershipId("LON-CENTRAL"),
                serviceTypeId("OIL_CHANGE"),
                nextWeekdaySlotUtc(12, 0),
                customerId(SEEDED_EMAIL_OLIVER),
                vehicleId(SEEDED_VIN_GOLF),
                null,
                null);

        HttpResult<AppointmentResponse> created = postAppointment(client, request, null, AppointmentResponse.class);
        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(created.body()).isNotNull();
        Long id = created.body().id();

        Appointment staleCopy = transactionTemplate.execute(
                status -> appointmentRepository.findById(id).orElseThrow());
        assertThat(staleCopy).isNotNull();
        assertThat(staleCopy.getVersion()).isEqualTo(0L);

        transactionTemplate.executeWithoutResult(status -> {
            Appointment current = appointmentRepository.findById(id).orElseThrow();
            current.cancel(Instant.now());
            appointmentRepository.saveAndFlush(current);
        });

        staleCopy.cancel(Instant.now().plusSeconds(10));
        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(
                status -> appointmentRepository.saveAndFlush(staleCopy)))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }

    private <T> HttpResult<T> postAppointment(
            RestClient client,
            CreateAppointmentRequest request,
            String idempotencyKey,
            Class<T> responseType) {
        return client.post()
                .uri("/api/v1/appointments")
                .headers(headers -> {
                    if (idempotencyKey != null) {
                        headers.set("Idempotency-Key", idempotencyKey);
                    }
                })
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .exchange((req, res) -> new HttpResult<>(
                        res.getStatusCode().value(),
                        res.getHeaders(),
                        res.getHeaders().getContentType(),
                        res.bodyTo(responseType)));
    }
}
