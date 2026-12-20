package com.trietng.scheduler.domain;

import java.util.List;

/**
 * Workshop bay equipment categories and compatibility rules.
 * Implementation driven via TDD in Wave 1A.
 */
public enum BayType {
    STANDARD,
    HEAVY_DUTY,
    EV_EQUIPPED,
    MOT_LANE;

    public boolean canAccommodate(BayType required) {
        throw new UnsupportedOperationException("Implement in Wave 1A TDD");
    }

    public int versatilityRank(BayType required) {
        throw new UnsupportedOperationException("Implement in Wave 1A TDD");
    }

    public static List<BayType> compatibleTypesFor(BayType required) {
        throw new UnsupportedOperationException("Implement in Wave 1A TDD");
    }
}
