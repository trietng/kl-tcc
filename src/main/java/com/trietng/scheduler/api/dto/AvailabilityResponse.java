package com.trietng.scheduler.api.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public record AvailabilityResponse(
        Long dealershipId,
        String dealershipCode,
        String timezone,
        Long serviceTypeId,
        String serviceTypeCode,
        int durationMinutes,
        LocalDate date,
        List<SlotAvailability> slots) {

    public record SlotAvailability(
            Instant startTime,
            Instant endTime,
            int availableBayCount,
            int availableTechnicianCount,
            boolean bookable) {
    }
}
