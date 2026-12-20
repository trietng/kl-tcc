package com.trietng.scheduler.service;

import com.trietng.scheduler.api.dto.AvailabilityResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Real-time availability computation service. Implemented via TDD in Wave 2A.
 */
@Service
public class AvailabilityService {

    public AvailabilityResponse findAvailability(
            Long dealershipId,
            Long serviceTypeId,
            LocalDate date,
            @Nullable Instant requestedStartTime) {
        throw new UnsupportedOperationException("Implement in Wave 2A TDD");
    }
}
