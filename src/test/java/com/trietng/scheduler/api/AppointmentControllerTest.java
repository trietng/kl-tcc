package com.trietng.scheduler.api;

import com.trietng.scheduler.api.dto.AppointmentResponse;
import com.trietng.scheduler.domain.AppointmentStatus;
import com.trietng.scheduler.domain.BayType;
import com.trietng.scheduler.domain.exception.DomainValidationException;
import com.trietng.scheduler.domain.exception.PreconditionFailedException;
import com.trietng.scheduler.domain.exception.ResourceConflictException;
import com.trietng.scheduler.domain.exception.ResourceNotFoundException;
import com.trietng.scheduler.service.AppointmentBookingService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(AppointmentController.class)
class AppointmentControllerTest {

    private static final String VALID_CREATE_JSON = """
            {
              "dealershipId": 1,
              "serviceTypeId": 2,
              "startTime": "2027-01-15T14:00:00Z",
              "customerId": 10,
              "vehicleId": 20
            }
            """;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AppointmentBookingService appointmentBookingService;

    private AppointmentResponse sampleResponse(Long id, AppointmentStatus status, Long version) {
        Instant start = Instant.parse("2027-01-15T14:00:00Z");
        Instant end = Instant.parse("2027-01-15T15:00:00Z");
        return new AppointmentResponse(
                id,
                1L,
                "NYC-01",
                10L,
                "Ada Lovelace",
                20L,
                "1HGCM82633A123456",
                2L,
                "OIL_CHANGE",
                5L,
                "BAY-1",
                BayType.STANDARD,
                7L,
                "Grace Hopper",
                start,
                end,
                status,
                version,
                Instant.parse("2027-01-10T09:00:00Z"),
                Instant.parse("2027-01-10T09:00:00Z"));
    }

    @Test
    void createsAppointmentWithLocationEtagAndIdempotencyKey() throws Exception {
        when(appointmentBookingService.bookAppointment(any(), eq("idem-123")))
                .thenReturn(sampleResponse(42L, AppointmentStatus.CONFIRMED, 0L));

        mockMvc.perform(post("/api/v1/appointments")
                        .header("Idempotency-Key", "idem-123")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_CREATE_JSON))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.LOCATION, "/api/v1/appointments/42"))
                .andExpect(header().string(HttpHeaders.ETAG, "\"0\""))
                .andExpect(jsonPath("$.id").value(42))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.version").value(0));

        verify(appointmentBookingService).bookAppointment(any(), eq("idem-123"));
    }

    @Test
    void createsAppointmentWithoutIdempotencyKey() throws Exception {
        when(appointmentBookingService.bookAppointment(any(), isNull()))
                .thenReturn(sampleResponse(43L, AppointmentStatus.CONFIRMED, 0L));

        mockMvc.perform(post("/api/v1/appointments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_CREATE_JSON))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.LOCATION, "/api/v1/appointments/43"))
                .andExpect(header().string(HttpHeaders.ETAG, "\"0\""));

        verify(appointmentBookingService).bookAppointment(any(), isNull());
    }

    @Test
    void returns400ProblemDetailWithFieldErrorsWhenValidationFails() throws Exception {
        String invalidJson = """
                {
                  "customer": {
                    "fullName": "",
                    "email": "not-an-email"
                  },
                  "vehicle": {
                    "vin": "INVALID",
                    "make": "Honda",
                    "model": "Civic",
                    "modelYear": 1800
                  }
                }
                """;

        mockMvc.perform(post("/api/v1/appointments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidJson))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors.dealershipId").exists())
                .andExpect(jsonPath("$.errors.serviceTypeId").exists())
                .andExpect(jsonPath("$.errors.startTime").exists())
                .andExpect(jsonPath("$.errors['customer.email']").exists())
                .andExpect(jsonPath("$.errors['vehicle.vin']").exists());

        verifyNoInteractions(appointmentBookingService);
    }

    @Test
    void mapsDomainValidationExceptionTo422ProblemDetail() throws Exception {
        when(appointmentBookingService.bookAppointment(any(), any()))
                .thenThrow(new DomainValidationException("OUTSIDE_OPERATING_HOURS", "Slot is outside operating hours"));

        mockMvc.perform(post("/api/v1/appointments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_CREATE_JSON))
                .andExpect(status().is(422))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("OUTSIDE_OPERATING_HOURS"));
    }

    @Test
    void mapsResourceConflictExceptionTo409ProblemDetail() throws Exception {
        when(appointmentBookingService.bookAppointment(any(), any()))
                .thenThrow(new ResourceConflictException("NO_CAPACITY", "No compatible bay and technician available"));

        mockMvc.perform(post("/api/v1/appointments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_CREATE_JSON))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("NO_CAPACITY"));
    }

    @Test
    void mapsOptimisticLockingFailureTo409ProblemDetail() throws Exception {
        when(appointmentBookingService.bookAppointment(any(), any()))
                .thenThrow(new ObjectOptimisticLockingFailureException("com.trietng.scheduler.domain.Appointment", 42L));

        mockMvc.perform(post("/api/v1/appointments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_CREATE_JSON))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("CONCURRENT_MODIFICATION"))
                .andExpect(jsonPath("$.detail").value(not(containsString("com.trietng"))));
    }

    @Test
    void mapsDataIntegrityViolationTo409ProblemDetailWithoutLeakingSql() throws Exception {
        when(appointmentBookingService.bookAppointment(any(), any()))
                .thenThrow(new DataIntegrityViolationException(
                        "ERROR: conflicting key value violates exclusion constraint \"excl_bay_time\""));

        mockMvc.perform(post("/api/v1/appointments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_CREATE_JSON))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("BOOKING_CONFLICT"))
                .andExpect(jsonPath("$.detail").value(not(containsString("excl_bay_time"))))
                .andExpect(jsonPath("$.detail").value(not(containsString("constraint"))));
    }

    @Test
    void getsAppointmentWithEtag() throws Exception {
        when(appointmentBookingService.getAppointment(42L))
                .thenReturn(sampleResponse(42L, AppointmentStatus.CONFIRMED, 3L));

        mockMvc.perform(get("/api/v1/appointments/42"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"3\""))
                .andExpect(jsonPath("$.id").value(42))
                .andExpect(jsonPath("$.bayNumber").value("BAY-1"));
    }

    @Test
    void returns404ProblemDetailWhenAppointmentNotFound() throws Exception {
        when(appointmentBookingService.getAppointment(999L))
                .thenThrow(new ResourceNotFoundException("APPOINTMENT_NOT_FOUND", "Appointment not found"));

        mockMvc.perform(get("/api/v1/appointments/999"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("APPOINTMENT_NOT_FOUND"));
    }

    @Test
    void listsAppointmentsWithOptionalFilters() throws Exception {
        LocalDate date = LocalDate.of(2027, 1, 15);
        when(appointmentBookingService.listAppointments(1L, date, "1HGCM82633A123456", AppointmentStatus.CONFIRMED))
                .thenReturn(List.of(sampleResponse(42L, AppointmentStatus.CONFIRMED, 0L)));

        mockMvc.perform(get("/api/v1/appointments")
                        .param("dealershipId", "1")
                        .param("date", "2027-01-15")
                        .param("vin", "1HGCM82633A123456")
                        .param("status", "CONFIRMED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(42));

        verify(appointmentBookingService).listAppointments(1L, date, "1HGCM82633A123456", AppointmentStatus.CONFIRMED);
    }

    @Test
    void listsAppointmentsWithoutFilters() throws Exception {
        when(appointmentBookingService.listAppointments(null, null, null, null)).thenReturn(List.of());

        mockMvc.perform(get("/api/v1/appointments"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());

        verify(appointmentBookingService).listAppointments(null, null, null, null);
    }

    @Test
    void cancelsAppointmentWithoutIfMatch() throws Exception {
        when(appointmentBookingService.cancelAppointment(42L, null))
                .thenReturn(sampleResponse(42L, AppointmentStatus.CANCELLED, 1L));

        mockMvc.perform(post("/api/v1/appointments/42/cancel"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"1\""))
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        verify(appointmentBookingService).cancelAppointment(42L, null);
    }

    @Test
    void cancelsAppointmentWithStrongIfMatch() throws Exception {
        when(appointmentBookingService.cancelAppointment(42L, 0L))
                .thenReturn(sampleResponse(42L, AppointmentStatus.CANCELLED, 1L));

        mockMvc.perform(post("/api/v1/appointments/42/cancel")
                        .header(HttpHeaders.IF_MATCH, "\"0\""))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"1\""));

        verify(appointmentBookingService).cancelAppointment(42L, 0L);
    }

    @Test
    void cancelsAppointmentWithWeakIfMatch() throws Exception {
        when(appointmentBookingService.cancelAppointment(42L, 2L))
                .thenReturn(sampleResponse(42L, AppointmentStatus.CANCELLED, 3L));

        mockMvc.perform(post("/api/v1/appointments/42/cancel")
                        .header(HttpHeaders.IF_MATCH, "W/\"2\""))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"3\""));

        verify(appointmentBookingService).cancelAppointment(42L, 2L);
    }

    @Test
    void treatsBlankIfMatchAsAbsent() throws Exception {
        when(appointmentBookingService.cancelAppointment(42L, null))
                .thenReturn(sampleResponse(42L, AppointmentStatus.CANCELLED, 1L));

        mockMvc.perform(post("/api/v1/appointments/42/cancel")
                        .header(HttpHeaders.IF_MATCH, "   "))
                .andExpect(status().isOk());

        verify(appointmentBookingService).cancelAppointment(42L, null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "\"-1\"", "W/\"bad\"", "\"\"", "W/"})
    void rejectsMalformedIfMatchWith400ProblemDetail(String badHeader) throws Exception {
        mockMvc.perform(post("/api/v1/appointments/42/cancel")
                        .header(HttpHeaders.IF_MATCH, badHeader))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("INVALID_REQUEST"));

        verifyNoInteractions(appointmentBookingService);
    }

    @Test
    void mapsPreconditionFailedExceptionTo412ProblemDetail() throws Exception {
        when(appointmentBookingService.cancelAppointment(42L, 0L))
                .thenThrow(new PreconditionFailedException("STALE_VERSION", "Appointment version mismatch"));

        mockMvc.perform(post("/api/v1/appointments/42/cancel")
                        .header(HttpHeaders.IF_MATCH, "\"0\""))
                .andExpect(status().isPreconditionFailed())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("STALE_VERSION"));
    }
}
