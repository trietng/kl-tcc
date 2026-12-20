package com.trietng.scheduler.domain;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Objects;

/**
 * Half-open UTC time interval {@code [start, end)}.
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
        Objects.requireNonNull(other, "other must not be null");
        return this.start.isBefore(other.end) && this.end.isAfter(other.start);
    }

    public boolean isWithinOperatingHours(ZoneId zone, LocalTime openTime, LocalTime closeTime) {
        Objects.requireNonNull(zone, "zone must not be null");
        Objects.requireNonNull(openTime, "openTime must not be null");
        Objects.requireNonNull(closeTime, "closeTime must not be null");
        ZonedDateTime startLocal = start.atZone(zone);
        ZonedDateTime endLocal = end.atZone(zone);
        return startLocal.toLocalDate().equals(endLocal.toLocalDate())
                && !startLocal.toLocalTime().isBefore(openTime)
                && !endLocal.toLocalTime().isAfter(closeTime);
    }

    public boolean isInFuture(Clock clock) {
        Objects.requireNonNull(clock, "clock must not be null");
        return start.isAfter(Instant.now(clock));
    }
}
