package com.trietng.scheduler.domain;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TimeSlotTest {

    private static final Instant T09 = Instant.parse("2026-07-15T09:00:00Z");
    private static final Instant T0930 = Instant.parse("2026-07-15T09:30:00Z");
    private static final Instant T10 = Instant.parse("2026-07-15T10:00:00Z");
    private static final Instant T1030 = Instant.parse("2026-07-15T10:30:00Z");
    private static final Instant T11 = Instant.parse("2026-07-15T11:00:00Z");

    @Test
    void constructorRejectsNullOrNonPositiveInterval() {
        assertThatThrownBy(() -> new TimeSlot(null, T10))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new TimeSlot(T09, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new TimeSlot(T10, T10))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TimeSlot(T11, T10))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void adjacentHalfOpenSlotsDoNotOverlap() {
        TimeSlot first = new TimeSlot(T09, T10);
        TimeSlot second = new TimeSlot(T10, T11);

        assertThat(first.overlaps(second)).isFalse();
        assertThat(second.overlaps(first)).isFalse();
    }

    @Test
    void disjointSlotsDoNotOverlap() {
        TimeSlot first = new TimeSlot(T09, T0930);
        TimeSlot second = new TimeSlot(T1030, T11);

        assertThat(first.overlaps(second)).isFalse();
        assertThat(second.overlaps(first)).isFalse();
    }

    @Test
    void overlappingSlotsDetectedSymmetrically() {
        TimeSlot nineToTen = new TimeSlot(T09, T10);
        TimeSlot nineThirtyToTenThirty = new TimeSlot(T0930, T1030);
        TimeSlot nineToEleven = new TimeSlot(T09, T11);
        TimeSlot nineThirtyToTen = new TimeSlot(T0930, T10);

        // Partial left/right overlap
        assertThat(nineToTen.overlaps(nineThirtyToTenThirty)).isTrue();
        assertThat(nineThirtyToTenThirty.overlaps(nineToTen)).isTrue();

        // Enclosing / enclosed
        assertThat(nineToEleven.overlaps(nineThirtyToTen)).isTrue();
        assertThat(nineThirtyToTen.overlaps(nineToEleven)).isTrue();

        // Identical
        assertThat(nineToTen.overlaps(new TimeSlot(T09, T10))).isTrue();
    }

    @Test
    void overlapsRejectsNullOther() {
        TimeSlot slot = new TimeSlot(T09, T10);
        assertThatThrownBy(() -> slot.overlaps(null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void operatingHoursChecksExactBoundariesAndRejectsOutsideOrMidnightSpan() {
        ZoneId utc = ZoneOffset.UTC;
        LocalTime open = LocalTime.of(8, 0);
        LocalTime close = LocalTime.of(18, 0);

        // Exact open to close
        assertThat(new TimeSlot(
                Instant.parse("2026-01-15T08:00:00Z"),
                Instant.parse("2026-01-15T18:00:00Z"))
                .isWithinOperatingHours(utc, open, close)).isTrue();

        // Ends exactly at close
        assertThat(new TimeSlot(
                Instant.parse("2026-01-15T17:00:00Z"),
                Instant.parse("2026-01-15T18:00:00Z"))
                .isWithinOperatingHours(utc, open, close)).isTrue();

        // Starts before open
        assertThat(new TimeSlot(
                Instant.parse("2026-01-15T07:59:59Z"),
                Instant.parse("2026-01-15T09:00:00Z"))
                .isWithinOperatingHours(utc, open, close)).isFalse();

        // Ends after close
        assertThat(new TimeSlot(
                Instant.parse("2026-01-15T17:00:00Z"),
                Instant.parse("2026-01-15T18:00:01Z"))
                .isWithinOperatingHours(utc, open, close)).isFalse();

        // Spans midnight
        assertThat(new TimeSlot(
                Instant.parse("2026-01-15T17:00:00Z"),
                Instant.parse("2026-01-16T09:00:00Z"))
                .isWithinOperatingHours(utc, open, close)).isFalse();
    }

    @Test
    void operatingHoursAppliesEuropeLondonBstOffsetInSummer() {
        ZoneId london = ZoneId.of("Europe/London");
        LocalTime open = LocalTime.of(8, 0);
        LocalTime close = LocalTime.of(18, 0);

        // 2026-07-15 is BST (UTC+1): 07:00Z..08:00Z == 08:00..09:00 BST (valid)
        assertThat(new TimeSlot(
                Instant.parse("2026-07-15T07:00:00Z"),
                Instant.parse("2026-07-15T08:00:00Z"))
                .isWithinOperatingHours(london, open, close)).isTrue();

        // 06:59Z == 07:59 BST (before open)
        assertThat(new TimeSlot(
                Instant.parse("2026-07-15T06:59:00Z"),
                Instant.parse("2026-07-15T08:00:00Z"))
                .isWithinOperatingHours(london, open, close)).isFalse();

        // 16:00Z..17:00Z == 17:00..18:00 BST (exact close, valid)
        assertThat(new TimeSlot(
                Instant.parse("2026-07-15T16:00:00Z"),
                Instant.parse("2026-07-15T17:00:00Z"))
                .isWithinOperatingHours(london, open, close)).isTrue();

        // 17:00Z..18:00Z == 18:00..19:00 BST (after close even though UTC looks valid)
        assertThat(new TimeSlot(
                Instant.parse("2026-07-15T17:00:00Z"),
                Instant.parse("2026-07-15T18:00:00Z"))
                .isWithinOperatingHours(london, open, close)).isFalse();
    }

    @Test
    void isInFutureRequiresStartStrictlyAfterClockNow() {
        Instant now = Instant.parse("2026-07-15T09:00:00Z");
        Clock fixedClock = Clock.fixed(now, ZoneOffset.UTC);

        assertThat(new TimeSlot(now.minusSeconds(1), now.plusSeconds(3600)).isInFuture(fixedClock)).isFalse();
        assertThat(new TimeSlot(now, now.plusSeconds(3600)).isInFuture(fixedClock)).isFalse();
        assertThat(new TimeSlot(now.plusSeconds(1), now.plusSeconds(3601)).isInFuture(fixedClock)).isTrue();
    }
}
