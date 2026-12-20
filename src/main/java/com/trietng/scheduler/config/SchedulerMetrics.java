package com.trietng.scheduler.config;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Objects;

@Component
public class SchedulerMetrics {

    public static final String BOOKING_REQUESTS_TOTAL = "scheduler.booking.requests.total";
    public static final String BOOKING_CONFLICTS_TOTAL = "scheduler.booking.conflicts.total";
    public static final String ALLOCATION_DURATION = "scheduler.allocation.duration";
    public static final String AVAILABILITY_LOOKUP_DURATION = "scheduler.availability.lookup.duration";

    private final MeterRegistry meterRegistry;

    public SchedulerMetrics(MeterRegistry meterRegistry) {
        this.meterRegistry = Objects.requireNonNull(meterRegistry, "meterRegistry must not be null");
    }

    public void recordBookingOutcome(String outcome, String dealershipCode) {
        Objects.requireNonNull(outcome, "outcome must not be null");
        Objects.requireNonNull(dealershipCode, "dealershipCode must not be null");
        Counter.builder(BOOKING_REQUESTS_TOTAL)
                .tag("outcome", outcome)
                .tag("dealership_code", dealershipCode)
                .register(meterRegistry)
                .increment();
    }

    public void recordConflict(String reason) {
        Objects.requireNonNull(reason, "reason must not be null");
        Counter.builder(BOOKING_CONFLICTS_TOTAL)
                .tag("reason", reason)
                .register(meterRegistry)
                .increment();
    }

    public void recordAllocationDuration(Duration duration) {
        Objects.requireNonNull(duration, "duration must not be null");
        Timer.builder(ALLOCATION_DURATION)
                .register(meterRegistry)
                .record(duration);
    }

    public void recordAvailabilityLookupDuration(Duration duration) {
        Objects.requireNonNull(duration, "duration must not be null");
        Timer.builder(AVAILABILITY_LOOKUP_DURATION)
                .register(meterRegistry)
                .record(duration);
    }
}
