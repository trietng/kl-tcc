package com.trietng.scheduler.domain;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Objects;

/**
 * Half-open UTC time interval {@code [start, end)}.
 * Behavior methods are implemented via TDD in Wave 1A.
 */
public record TimeSlot(Instant start, Instant end) {

    public TimeSlot {
        Objects.requireNonNull(start, "start must not be null");
        Objects.requireNonNull(end, "end must not be null");
        if (!end.isAfter(start)) {
            throw new IllegalArgumentException("end must be strictly after start");
        }
    }

    public boolean overlaps(TimeSlot other) {
        throw new UnsupportedOperationException("Implement in Wave 1A TDD");
    }

    public boolean isWithinOperatingHours(ZoneId zone, LocalTime openTime, LocalTime closeTime) {
        throw new UnsupportedOperationException("Implement in Wave 1A TDD");
    }

    public boolean isInFuture(Clock clock) {
        throw new UnsupportedOperationException("Implement in Wave 1A TDD");
    }
}
