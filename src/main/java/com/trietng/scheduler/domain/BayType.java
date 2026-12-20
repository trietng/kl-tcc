package com.trietng.scheduler.domain;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Workshop bay equipment categories and compatibility rules.
 */
public enum BayType {
    STANDARD,
    HEAVY_DUTY,
    EV_EQUIPPED,
    MOT_LANE;

    public boolean canAccommodate(BayType required) {
        Objects.requireNonNull(required, "required must not be null");
        if (this == required) {
            return true;
        }
        return required == STANDARD && (this == HEAVY_DUTY || this == EV_EQUIPPED);
    }

    public int versatilityRank(BayType required) {
        if (!canAccommodate(required)) {
            throw new IllegalArgumentException(
                    "Bay type " + this + " cannot accommodate required bay type " + required);
        }
        if (this == required) {
            return 0;
        }
        return this == HEAVY_DUTY ? 1 : 2;
    }

    public static List<BayType> compatibleTypesFor(BayType required) {
        Objects.requireNonNull(required, "required must not be null");
        return Arrays.stream(values())
                .filter(candidate -> candidate.canAccommodate(required))
                .sorted(Comparator.comparingInt(candidate -> candidate.versatilityRank(required)))
                .toList();
    }
}
