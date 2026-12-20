package com.trietng.scheduler.domain;

import com.trietng.scheduler.domain.exception.ResourceConflictException;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Pure scarcity-preserving resource allocator.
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
        Objects.requireNonNull(serviceType, "serviceType must not be null");
        Objects.requireNonNull(candidateBays, "candidateBays must not be null");
        Objects.requireNonNull(busyBayIds, "busyBayIds must not be null");
        Objects.requireNonNull(candidateTechnicians, "candidateTechnicians must not be null");
        Objects.requireNonNull(busyTechnicianIds, "busyTechnicianIds must not be null");

        BayType requiredBayType = serviceType.getRequiredBayType();
        ServiceBay selectedBay = candidateBays.stream()
                .filter(ServiceBay::isActive)
                .filter(bay -> bay.getBayType().canAccommodate(requiredBayType))
                .filter(bay -> !busyBayIds.contains(bay.getId()))
                .min(Comparator.comparingInt((ServiceBay bay) -> bay.getBayType().versatilityRank(requiredBayType))
                        .thenComparing(ServiceBay::getId))
                .orElseThrow(() -> new ResourceConflictException(
                        "NO_COMPATIBLE_BAY_AVAILABLE",
                        "No compatible service bay available for required type " + requiredBayType));

        QualificationCode requiredQualification = serviceType.getRequiredQualification();
        Technician selectedTechnician = candidateTechnicians.stream()
                .filter(Technician::isActive)
                .filter(tech -> tech.getQualifications().contains(requiredQualification))
                .filter(tech -> !busyTechnicianIds.contains(tech.getId()))
                .min(Comparator.comparingInt((Technician tech) -> tech.getQualifications().size())
                        .thenComparing(Technician::getId))
                .orElseThrow(() -> new ResourceConflictException(
                        "NO_QUALIFIED_TECHNICIAN_AVAILABLE",
                        "No qualified technician available for qualification " + requiredQualification));

        return new Allocation(selectedBay, selectedTechnician);
    }
}
