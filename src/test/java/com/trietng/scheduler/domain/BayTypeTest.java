package com.trietng.scheduler.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BayTypeTest {

    @ParameterizedTest
    @EnumSource(BayType.class)
    void exactMatchAlwaysAccommodatesWithZeroRank(BayType type) {
        assertThat(type.canAccommodate(type)).isTrue();
        assertThat(type.versatilityRank(type)).isZero();
    }

    @Test
    void standardJobAllowsFallbackToHeavyDutyAndEvEquippedButNeverMotLane() {
        assertThat(BayType.STANDARD.canAccommodate(BayType.STANDARD)).isTrue();
        assertThat(BayType.HEAVY_DUTY.canAccommodate(BayType.STANDARD)).isTrue();
        assertThat(BayType.EV_EQUIPPED.canAccommodate(BayType.STANDARD)).isTrue();
        assertThat(BayType.MOT_LANE.canAccommodate(BayType.STANDARD)).isFalse();
    }

    @Test
    void specialistJobsRequireExactBayMatch() {
        assertThat(BayType.STANDARD.canAccommodate(BayType.HEAVY_DUTY)).isFalse();
        assertThat(BayType.EV_EQUIPPED.canAccommodate(BayType.HEAVY_DUTY)).isFalse();
        assertThat(BayType.MOT_LANE.canAccommodate(BayType.HEAVY_DUTY)).isFalse();

        assertThat(BayType.STANDARD.canAccommodate(BayType.EV_EQUIPPED)).isFalse();
        assertThat(BayType.HEAVY_DUTY.canAccommodate(BayType.EV_EQUIPPED)).isFalse();
        assertThat(BayType.MOT_LANE.canAccommodate(BayType.EV_EQUIPPED)).isFalse();

        assertThat(BayType.STANDARD.canAccommodate(BayType.MOT_LANE)).isFalse();
        assertThat(BayType.HEAVY_DUTY.canAccommodate(BayType.MOT_LANE)).isFalse();
        assertThat(BayType.EV_EQUIPPED.canAccommodate(BayType.MOT_LANE)).isFalse();
    }

    @Test
    void versatilityRankPrefersStandardThenHeavyDutyThenEvEquippedForStandardJob() {
        assertThat(BayType.STANDARD.versatilityRank(BayType.STANDARD)).isZero();
        assertThat(BayType.HEAVY_DUTY.versatilityRank(BayType.STANDARD)).isEqualTo(1);
        assertThat(BayType.EV_EQUIPPED.versatilityRank(BayType.STANDARD)).isEqualTo(2);
    }

    @Test
    void versatilityRankThrowsForIncompatibleBay() {
        assertThatThrownBy(() -> BayType.MOT_LANE.versatilityRank(BayType.STANDARD))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BayType.STANDARD.versatilityRank(BayType.EV_EQUIPPED))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BayType.HEAVY_DUTY.versatilityRank(BayType.MOT_LANE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nullRequiredTypeThrowsNullPointerException() {
        assertThatThrownBy(() -> BayType.STANDARD.canAccommodate(null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> BayType.STANDARD.versatilityRank(null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> BayType.compatibleTypesFor(null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void compatibleTypesForReturnsImmutableListOrderedByVersatilityRank() {
        List<BayType> forStandard = BayType.compatibleTypesFor(BayType.STANDARD);
        assertThat(forStandard).containsExactly(BayType.STANDARD, BayType.HEAVY_DUTY, BayType.EV_EQUIPPED);
        assertThatThrownBy(() -> forStandard.add(BayType.MOT_LANE))
                .isInstanceOf(UnsupportedOperationException.class);

        assertThat(BayType.compatibleTypesFor(BayType.HEAVY_DUTY)).containsExactly(BayType.HEAVY_DUTY);
        assertThat(BayType.compatibleTypesFor(BayType.EV_EQUIPPED)).containsExactly(BayType.EV_EQUIPPED);
        assertThat(BayType.compatibleTypesFor(BayType.MOT_LANE)).containsExactly(BayType.MOT_LANE);
    }
}
