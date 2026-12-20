package com.trietng.scheduler.service;

import com.trietng.scheduler.api.dto.AppointmentResponse;
import com.trietng.scheduler.api.dto.CreateAppointmentRequest;
import com.trietng.scheduler.domain.AppointmentStatus;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;

/**
 * Atomic booking and lifecycle service. Implemented via TDD in Wave 2A.
 */
@Service
public class AppointmentBookingService {

    public AppointmentResponse bookAppointment(
            CreateAppointmentRequest request,
            @Nullable String idempotencyKey) {
        throw new UnsupportedOperationException("Implement in Wave 2A TDD");
    }

    public AppointmentResponse getAppointment(Long id) {
        throw new UnsupportedOperationException("Implement in Wave 2A TDD");
    }

    public List<AppointmentResponse> listAppointments(
            @Nullable Long dealershipId,
            @Nullable LocalDate date,
            @Nullable String vin,
            @Nullable AppointmentStatus status) {
        throw new UnsupportedOperationException("Implement in Wave 2A TDD");
    }

    public AppointmentResponse cancelAppointment(Long id, @Nullable Long expectedVersion) {
        throw new UnsupportedOperationException("Implement in Wave 2A TDD");
    }
}
