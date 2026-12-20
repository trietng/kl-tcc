package com.trietng.scheduler.api;

import com.trietng.scheduler.api.dto.AppointmentResponse;
import com.trietng.scheduler.api.dto.CreateAppointmentRequest;
import com.trietng.scheduler.domain.AppointmentStatus;
import com.trietng.scheduler.service.AppointmentBookingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/v1/appointments")
@Tag(name = "Appointments", description = "Appointment booking, retrieval, listing, and cancellation")
public class AppointmentController {

    private final AppointmentBookingService appointmentBookingService;

    public AppointmentController(AppointmentBookingService appointmentBookingService) {
        this.appointmentBookingService = appointmentBookingService;
    }

    @PostMapping
    @Operation(summary = "Book a new service appointment")
    public ResponseEntity<AppointmentResponse> createAppointment(
            @Valid @RequestBody CreateAppointmentRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) @Nullable String idempotencyKey) {
        AppointmentResponse response = appointmentBookingService.bookAppointment(request, idempotencyKey);
        URI location = URI.create("/api/v1/appointments/" + response.id());
        return ResponseEntity.created(location)
                .eTag(String.valueOf(response.version()))
                .body(response);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Fetch a single appointment by ID")
    public ResponseEntity<AppointmentResponse> getAppointment(@PathVariable Long id) {
        AppointmentResponse response = appointmentBookingService.getAppointment(id);
        return ResponseEntity.ok()
                .eTag(String.valueOf(response.version()))
                .body(response);
    }

    @GetMapping
    @Operation(summary = "List appointments with optional filters")
    public List<AppointmentResponse> listAppointments(
            @RequestParam(required = false) @Nullable Long dealershipId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @Nullable LocalDate date,
            @RequestParam(required = false) @Nullable String vin,
            @RequestParam(required = false) @Nullable AppointmentStatus status) {
        return appointmentBookingService.listAppointments(dealershipId, date, vin, status);
    }

    @PostMapping("/{id}/cancel")
    @Operation(summary = "Cancel an existing appointment with optional If-Match optimistic concurrency check")
    public ResponseEntity<AppointmentResponse> cancelAppointment(
            @PathVariable Long id,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) @Nullable String ifMatch) {
        Long expectedVersion = parseIfMatch(ifMatch);
        AppointmentResponse response = appointmentBookingService.cancelAppointment(id, expectedVersion);
        return ResponseEntity.ok()
                .eTag(String.valueOf(response.version()))
                .body(response);
    }

    private static @Nullable Long parseIfMatch(@Nullable String header) {
        if (header == null || header.isBlank()) {
            return null;
        }
        String candidate = header.trim();
        if (candidate.startsWith("W/")) {
            candidate = candidate.substring(2).trim();
        }
        if (candidate.length() >= 2 && candidate.startsWith("\"") && candidate.endsWith("\"")) {
            candidate = candidate.substring(1, candidate.length() - 1);
        }
        if (candidate.isEmpty() || !candidate.chars().allMatch(c -> c >= '0' && c <= '9')) {
            throw new IllegalArgumentException("Invalid If-Match header; expected a non-negative integer version");
        }
        try {
            return Long.parseLong(candidate);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Invalid If-Match header; expected a non-negative integer version");
        }
    }
}
