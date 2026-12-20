package com.trietng.scheduler.domain;

import java.util.List;
import java.util.Set;

/**
 * Pure scarcity-preserving resource allocator.
 * Implementation driven via TDD in Wave 1A.
 */
public class ResourceAllocator {

    public record Allocation(ServiceBay bay, Technician technician) {
    }

    public Allocation allocate(
            ServiceType serviceType,
            List<ServiceBay> candidateBays,
            Set<Long> busyBayIds,
            List<Technician> candidateTechnicians,
            Set<Long> busyTechnicianIds) {
        throw new UnsupportedOperationException("Implement in Wave 1A TDD");
    }
}
