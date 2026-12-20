package com.trietng.scheduler.api;

import com.trietng.scheduler.api.dto.AvailabilityResponse;
import com.trietng.scheduler.service.AvailabilityService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.LocalDate;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Availability", description = "Real-time workshop slot availability queries")
public class AvailabilityController {

    private final AvailabilityService availabilityService;

    public AvailabilityController(AvailabilityService availabilityService) {
        this.availabilityService = availabilityService;
    }

    @GetMapping("/dealerships/{dealershipId}/availability")
    @Operation(summary = "Find bookable time slots for a dealership, service type, and local date")
    public AvailabilityResponse findAvailability(
            @PathVariable Long dealershipId,
            @RequestParam Long serviceTypeId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(name = "startTime", required = false) @Nullable Instant startTime) {
        return availabilityService.findAvailability(dealershipId, serviceTypeId, date, startTime);
    }
}
