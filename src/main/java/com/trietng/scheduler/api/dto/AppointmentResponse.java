package com.trietng.scheduler.api.dto;

import com.trietng.scheduler.domain.AppointmentStatus;
import com.trietng.scheduler.domain.BayType;

import java.time.Instant;

public record AppointmentResponse(
        Long id,
        Long dealershipId,
        String dealershipCode,
        Long customerId,
        String customerName,
        Long vehicleId,
        String vin,
        Long serviceTypeId,
        String serviceTypeCode,
        Long serviceBayId,
        String bayNumber,
        BayType bayType,
        Long technicianId,
        String technicianName,
        Instant startTime,
        Instant endTime,
        AppointmentStatus status,
        Long version,
        Instant createdAt,
        Instant updatedAt) {
}
