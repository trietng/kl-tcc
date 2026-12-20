package com.trietng.scheduler.service;

import com.trietng.scheduler.api.dto.AvailabilityResponse;
import com.trietng.scheduler.config.SchedulerMetrics;
import com.trietng.scheduler.domain.Appointment;
import com.trietng.scheduler.domain.AppointmentStatus;
import com.trietng.scheduler.domain.BayType;
import com.trietng.scheduler.domain.Dealership;
import com.trietng.scheduler.domain.ServiceBay;
import com.trietng.scheduler.domain.ServiceType;
import com.trietng.scheduler.domain.Technician;
import com.trietng.scheduler.domain.TimeSlot;
import com.trietng.scheduler.domain.exception.ResourceNotFoundException;
import com.trietng.scheduler.repository.AppointmentRepository;
import com.trietng.scheduler.repository.DealershipRepository;
import com.trietng.scheduler.repository.ServiceBayRepository;
import com.trietng.scheduler.repository.ServiceTypeRepository;
import com.trietng.scheduler.repository.TechnicianRepository;
import io.micrometer.observation.annotation.Observed;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Real-time availability computation service using half-open UTC intervals.
 */
@Service
public class AvailabilityService {

    private static final Duration SLOT_STEP = Duration.ofMinutes(30);

    private final DealershipRepository dealershipRepository;
    private final ServiceTypeRepository serviceTypeRepository;
    private final ServiceBayRepository serviceBayRepository;
    private final TechnicianRepository technicianRepository;
    private final AppointmentRepository appointmentRepository;
    private final SchedulerMetrics schedulerMetrics;
    private final Clock clock;

    public AvailabilityService(
            DealershipRepository dealershipRepository,
            ServiceTypeRepository serviceTypeRepository,
            ServiceBayRepository serviceBayRepository,
            TechnicianRepository technicianRepository,
            AppointmentRepository appointmentRepository,
            SchedulerMetrics schedulerMetrics,
            Clock clock) {
        this.dealershipRepository = Objects.requireNonNull(dealershipRepository, "dealershipRepository must not be null");
        this.serviceTypeRepository = Objects.requireNonNull(serviceTypeRepository, "serviceTypeRepository must not be null");
        this.serviceBayRepository = Objects.requireNonNull(serviceBayRepository, "serviceBayRepository must not be null");
        this.technicianRepository = Objects.requireNonNull(technicianRepository, "technicianRepository must not be null");
        this.appointmentRepository = Objects.requireNonNull(appointmentRepository, "appointmentRepository must not be null");
        this.schedulerMetrics = Objects.requireNonNull(schedulerMetrics, "schedulerMetrics must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional(readOnly = true)
    @Observed(name = "scheduler.availability.lookup")
    public AvailabilityResponse findAvailability(
            Long dealershipId,
            Long serviceTypeId,
            LocalDate date,
            @Nullable Instant requestedStartTime) {
        long startNanos = System.nanoTime();
        try {
            Dealership dealership = dealershipRepository.findById(dealershipId)
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "DEALERSHIP_NOT_FOUND", "Dealership not found: " + dealershipId));
            ServiceType serviceType = serviceTypeRepository.findById(serviceTypeId)
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "SERVICE_TYPE_NOT_FOUND", "Service type not found: " + serviceTypeId));

            ZoneId zone = ZoneId.of(dealership.getTimezone());
            int durationMinutes = serviceType.getDurationMinutes();
            Duration serviceDuration = Duration.ofMinutes(durationMinutes);

            List<ServiceBay> compatibleBays = serviceBayRepository
                    .findByDealershipIdAndActiveTrueAndBayTypeInOrderByIdAsc(
                            dealershipId, BayType.compatibleTypesFor(serviceType.getRequiredBayType()));
            List<Technician> qualifiedTechnicians = technicianRepository
                    .findActiveQualified(dealershipId, serviceType.getRequiredQualification());

            List<TimeSlot> candidates;
            Instant windowStart;
            Instant windowEnd;
            if (requestedStartTime != null) {
                TimeSlot singleSlot = new TimeSlot(requestedStartTime, requestedStartTime.plus(serviceDuration));
                candidates = List.of(singleSlot);
                windowStart = singleSlot.start();
                windowEnd = singleSlot.end();
            } else {
                ZonedDateTime dayStart = date.atTime(dealership.getOpenTime()).atZone(zone);
                ZonedDateTime dayEnd = date.atTime(dealership.getCloseTime()).atZone(zone);
                windowStart = dayStart.toInstant();
                windowEnd = dayEnd.toInstant();
                candidates = buildDailyCandidateSlots(windowStart, windowEnd, serviceDuration);
            }

            List<Appointment> overlappingAppointments = candidates.isEmpty()
                    ? List.of()
                    : appointmentRepository.findOverlappingByDealership(
                            dealershipId, AppointmentStatus.CONFIRMED, windowStart, windowEnd);

            List<AvailabilityResponse.SlotAvailability> slotAvailabilities = candidates.stream()
                    .map(slot -> evaluateSlot(slot, zone, dealership, compatibleBays, qualifiedTechnicians, overlappingAppointments))
                    .toList();

            return new AvailabilityResponse(
                    dealership.getId(),
                    dealership.getCode(),
                    dealership.getTimezone(),
                    serviceType.getId(),
                    serviceType.getCode(),
                    durationMinutes,
                    date,
                    slotAvailabilities);
        } finally {
            schedulerMetrics.recordAvailabilityLookupDuration(Duration.ofNanos(System.nanoTime() - startNanos));
        }
    }

    private List<TimeSlot> buildDailyCandidateSlots(Instant windowStart, Instant windowEnd, Duration serviceDuration) {
        List<TimeSlot> slots = new ArrayList<>();
        Instant cursor = windowStart;
        while (!cursor.plus(serviceDuration).isAfter(windowEnd)) {
            slots.add(new TimeSlot(cursor, cursor.plus(serviceDuration)));
            cursor = cursor.plus(SLOT_STEP);
        }
        return slots;
    }

    private AvailabilityResponse.SlotAvailability evaluateSlot(
            TimeSlot slot,
            ZoneId zone,
            Dealership dealership,
            List<ServiceBay> compatibleBays,
            List<Technician> qualifiedTechnicians,
            List<Appointment> overlappingAppointments) {
        Set<Long> busyBayIds = new HashSet<>();
        Set<Long> busyTechnicianIds = new HashSet<>();
        for (Appointment appointment : overlappingAppointments) {
            TimeSlot existing = new TimeSlot(appointment.getStartTime(), appointment.getEndTime());
            if (slot.overlaps(existing)) {
                busyBayIds.add(appointment.getServiceBay().getId());
                busyTechnicianIds.add(appointment.getTechnician().getId());
            }
        }

        int availableBayCount = (int) compatibleBays.stream()
                .filter(ServiceBay::isActive)
                .filter(bay -> !busyBayIds.contains(bay.getId()))
                .count();
        int availableTechnicianCount = (int) qualifiedTechnicians.stream()
                .filter(Technician::isActive)
                .filter(tech -> !busyTechnicianIds.contains(tech.getId()))
                .count();
        boolean bookable = slot.isInFuture(clock)
                && slot.isWithinOperatingHours(zone, dealership.getOpenTime(), dealership.getCloseTime())
                && availableBayCount > 0
                && availableTechnicianCount > 0;

        return new AvailabilityResponse.SlotAvailability(
                slot.start(),
                slot.end(),
                availableBayCount,
                availableTechnicianCount,
                bookable);
    }
}
