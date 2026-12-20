package com.trietng.scheduler.service;

import com.trietng.scheduler.api.dto.AppointmentResponse;
import com.trietng.scheduler.api.dto.CreateAppointmentRequest;
import com.trietng.scheduler.api.mapper.SchedulerMapper;
import com.trietng.scheduler.config.SchedulerMetrics;
import com.trietng.scheduler.domain.Appointment;
import com.trietng.scheduler.domain.AppointmentStatus;
import com.trietng.scheduler.domain.BayType;
import com.trietng.scheduler.domain.Customer;
import com.trietng.scheduler.domain.Dealership;
import com.trietng.scheduler.domain.ResourceAllocator;
import com.trietng.scheduler.domain.ServiceBay;
import com.trietng.scheduler.domain.ServiceType;
import com.trietng.scheduler.domain.Technician;
import com.trietng.scheduler.domain.TimeSlot;
import com.trietng.scheduler.domain.Vehicle;
import com.trietng.scheduler.domain.exception.DomainValidationException;
import com.trietng.scheduler.domain.exception.PreconditionFailedException;
import com.trietng.scheduler.domain.exception.ResourceConflictException;
import com.trietng.scheduler.domain.exception.ResourceNotFoundException;
import com.trietng.scheduler.repository.AppointmentRepository;
import com.trietng.scheduler.repository.CustomerRepository;
import com.trietng.scheduler.repository.DealershipRepository;
import com.trietng.scheduler.repository.ServiceBayRepository;
import com.trietng.scheduler.repository.ServiceTypeRepository;
import com.trietng.scheduler.repository.TechnicianRepository;
import com.trietng.scheduler.repository.VehicleRepository;
import io.micrometer.observation.annotation.Observed;
import jakarta.persistence.criteria.Predicate;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Atomic booking and lifecycle service enforcing canonical lock ordering,
 * idempotency, scarcity-preserving allocation, and optimistic concurrency checks.
 */
@Service
public class AppointmentBookingService {

    private static final Logger log = LoggerFactory.getLogger(AppointmentBookingService.class);
    private static final Sort DEFAULT_LIST_SORT = Sort.by(Sort.Order.asc("startTime"), Sort.Order.asc("id"));

    private final ResourceAllocator resourceAllocator = new ResourceAllocator();

    private final DealershipRepository dealershipRepository;
    private final ServiceTypeRepository serviceTypeRepository;
    private final ServiceBayRepository serviceBayRepository;
    private final TechnicianRepository technicianRepository;
    private final CustomerRepository customerRepository;
    private final VehicleRepository vehicleRepository;
    private final AppointmentRepository appointmentRepository;
    private final SchedulerMapper schedulerMapper;
    private final SchedulerMetrics schedulerMetrics;
    private final Clock clock;

    public AppointmentBookingService(
            DealershipRepository dealershipRepository,
            ServiceTypeRepository serviceTypeRepository,
            ServiceBayRepository serviceBayRepository,
            TechnicianRepository technicianRepository,
            CustomerRepository customerRepository,
            VehicleRepository vehicleRepository,
            AppointmentRepository appointmentRepository,
            SchedulerMapper schedulerMapper,
            SchedulerMetrics schedulerMetrics,
            Clock clock) {
        this.dealershipRepository = Objects.requireNonNull(dealershipRepository, "dealershipRepository must not be null");
        this.serviceTypeRepository = Objects.requireNonNull(serviceTypeRepository, "serviceTypeRepository must not be null");
        this.serviceBayRepository = Objects.requireNonNull(serviceBayRepository, "serviceBayRepository must not be null");
        this.technicianRepository = Objects.requireNonNull(technicianRepository, "technicianRepository must not be null");
        this.customerRepository = Objects.requireNonNull(customerRepository, "customerRepository must not be null");
        this.vehicleRepository = Objects.requireNonNull(vehicleRepository, "vehicleRepository must not be null");
        this.appointmentRepository = Objects.requireNonNull(appointmentRepository, "appointmentRepository must not be null");
        this.schedulerMapper = Objects.requireNonNull(schedulerMapper, "schedulerMapper must not be null");
        this.schedulerMetrics = Objects.requireNonNull(schedulerMetrics, "schedulerMetrics must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional
    @Observed(name = "scheduler.booking.create")
    public AppointmentResponse bookAppointment(
            CreateAppointmentRequest request,
            @Nullable String idempotencyKey) {
        long startNanos = System.nanoTime();
        try {
            String normalizedKey = normalizeBlankToNull(idempotencyKey);
            if (normalizedKey != null) {
                Optional<Appointment> existing = appointmentRepository.findByIdempotencyKey(normalizedKey);
                if (existing.isPresent()) {
                    return handleIdempotencyHit(existing.get(), request);
                }
            }

            Dealership dealership = dealershipRepository.findById(request.dealershipId())
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "DEALERSHIP_NOT_FOUND", "Dealership not found: " + request.dealershipId()));
            ServiceType serviceType = serviceTypeRepository.findById(request.serviceTypeId())
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "SERVICE_TYPE_NOT_FOUND", "Service type not found: " + request.serviceTypeId()));

            TimeSlot slot = new TimeSlot(
                    request.startTime(),
                    request.startTime().plus(Duration.ofMinutes(serviceType.getDurationMinutes())));
            if (!slot.isInFuture(clock)) {
                throw new DomainValidationException(
                        "START_TIME_IN_PAST", "Appointment start time must be in the future");
            }
            ZoneId zone = ZoneId.of(dealership.getTimezone());
            if (!slot.isWithinOperatingHours(zone, dealership.getOpenTime(), dealership.getCloseTime())) {
                throw new DomainValidationException(
                        "OUTSIDE_OPERATING_HOURS",
                        "Appointment must fall within dealership operating hours on the same business day");
            }

            Vehicle vehicle = resolveOrCreateVehicle(request);
            Customer customer = vehicle.getCustomer();

            // Canonical lock order: vehicle -> service_bays (ASC) -> technicians (ASC)
            Vehicle lockedVehicle = vehicleRepository.findByIdForUpdate(vehicle.getId())
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "VEHICLE_NOT_FOUND", "Vehicle not found: " + vehicle.getId()));

            if (appointmentRepository.existsOverlappingForVehicle(
                    lockedVehicle.getId(), AppointmentStatus.CONFIRMED, slot.start(), slot.end())) {
                schedulerMetrics.recordConflict("vehicle_busy");
                schedulerMetrics.recordBookingOutcome("conflict", dealership.getCode());
                log.info("booking_outcome=conflict reason=vehicle_busy dealershipId={} vehicleId={}",
                        dealership.getId(), lockedVehicle.getId());
                throw new ResourceConflictException(
                        "VEHICLE_ALREADY_BOOKED", "Vehicle already has a conflicting confirmed appointment");
            }

            List<ServiceBay> candidateBays = serviceBayRepository.findActiveCompatibleForUpdate(
                    dealership.getId(), BayType.compatibleTypesFor(serviceType.getRequiredBayType()));
            List<Technician> candidateTechnicians = technicianRepository.findActiveQualifiedForUpdate(
                    dealership.getId(), serviceType.getRequiredQualification());

            List<Appointment> overlapping = appointmentRepository.findOverlappingByDealership(
                    dealership.getId(), AppointmentStatus.CONFIRMED, slot.start(), slot.end());
            Set<Long> busyBayIds = new HashSet<>();
            Set<Long> busyTechnicianIds = new HashSet<>();
            for (Appointment appointment : overlapping) {
                busyBayIds.add(appointment.getServiceBay().getId());
                busyTechnicianIds.add(appointment.getTechnician().getId());
            }

            ResourceAllocator.Allocation allocation = allocateOrRecordConflict(
                    serviceType, candidateBays, busyBayIds, candidateTechnicians, busyTechnicianIds,
                    dealership, lockedVehicle.getId());

            Instant now = Instant.now(clock);
            Appointment appointment = new Appointment(
                    dealership, customer, lockedVehicle, serviceType,
                    allocation.bay(), allocation.technician(),
                    slot.start(), slot.end(), normalizedKey, now);

            Appointment saved;
            try {
                saved = appointmentRepository.saveAndFlush(appointment);
            } catch (DataIntegrityViolationException ex) {
                schedulerMetrics.recordConflict("exclusion_violation");
                schedulerMetrics.recordBookingOutcome("conflict", dealership.getCode());
                log.info("booking_outcome=conflict reason=exclusion_violation dealershipId={} vehicleId={} serviceBayId={} technicianId={}",
                        dealership.getId(), lockedVehicle.getId(),
                        allocation.bay().getId(), allocation.technician().getId());
                throw new ResourceConflictException(
                        "BOOKING_CONFLICT",
                        "The requested booking conflicts with an existing reservation",
                        ex);
            }

            schedulerMetrics.recordBookingOutcome("confirmed", dealership.getCode());
            log.info("booking_outcome=confirmed appointmentId={} dealershipId={} vehicleId={} serviceBayId={} technicianId={}",
                    saved.getId(), dealership.getId(), lockedVehicle.getId(),
                    allocation.bay().getId(), allocation.technician().getId());
            return schedulerMapper.toAppointmentResponse(saved);
        } finally {
            schedulerMetrics.recordAllocationDuration(Duration.ofNanos(System.nanoTime() - startNanos));
        }
    }

    @Transactional(readOnly = true)
    public AppointmentResponse getAppointment(Long id) {
        Appointment appointment = appointmentRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "APPOINTMENT_NOT_FOUND", "Appointment not found: " + id));
        return schedulerMapper.toAppointmentResponse(appointment);
    }

    @Transactional(readOnly = true)
    public List<AppointmentResponse> listAppointments(
            @Nullable Long dealershipId,
            @Nullable LocalDate date,
            @Nullable String vin,
            @Nullable AppointmentStatus status) {
        Instant dayStart;
        Instant dayEnd;
        if (date != null) {
            ZoneId zone = dealershipId != null
                    ? dealershipRepository.findById(dealershipId)
                            .map(d -> ZoneId.of(d.getTimezone()))
                            .orElse(ZoneOffset.UTC)
                    : ZoneOffset.UTC;
            dayStart = date.atStartOfDay(zone).toInstant();
            dayEnd = date.plusDays(1).atStartOfDay(zone).toInstant();
        } else {
            dayStart = null;
            dayEnd = null;
        }
        String normalizedVin = (vin == null || vin.isBlank()) ? null : normalizeVin(vin);

        Specification<Appointment> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (dealershipId != null) {
                predicates.add(cb.equal(root.get("dealership").get("id"), dealershipId));
            }
            if (dayStart != null && dayEnd != null) {
                predicates.add(cb.lessThan(root.get("startTime"), dayEnd));
                predicates.add(cb.greaterThan(root.get("endTime"), dayStart));
            }
            if (normalizedVin != null) {
                predicates.add(cb.equal(root.get("vehicle").get("vin"), normalizedVin));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };

        return appointmentRepository.findAll(spec, DEFAULT_LIST_SORT).stream()
                .map(schedulerMapper::toAppointmentResponse)
                .toList();
    }

    @Transactional
    public AppointmentResponse cancelAppointment(Long id, @Nullable Long expectedVersion) {
        Appointment appointment = appointmentRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "APPOINTMENT_NOT_FOUND", "Appointment not found: " + id));
        if (expectedVersion != null && !expectedVersion.equals(appointment.getVersion())) {
            throw new PreconditionFailedException(
                    "ETAG_MISMATCH",
                    "Expected version " + expectedVersion + " does not match current version " + appointment.getVersion());
        }
        if (appointment.getStatus() == AppointmentStatus.CANCELLED) {
            throw new ResourceConflictException(
                    "APPOINTMENT_ALREADY_CANCELLED", "Appointment is already cancelled: " + id);
        }
        appointment.cancel(Instant.now(clock));
        Appointment saved = appointmentRepository.saveAndFlush(appointment);
        log.info("booking_outcome=cancelled appointmentId={} dealershipId={}",
                saved.getId(), saved.getDealership().getId());
        return schedulerMapper.toAppointmentResponse(saved);
    }

    private AppointmentResponse handleIdempotencyHit(Appointment existing, CreateAppointmentRequest request) {
        boolean vehicleMatches = (request.vehicleId() != null
                && request.vehicleId().equals(existing.getVehicle().getId()))
                || (request.vehicle() != null
                && normalizeVin(request.vehicle().vin()).equals(existing.getVehicle().getVin()));
        boolean payloadMatches = Objects.equals(request.dealershipId(), existing.getDealership().getId())
                && Objects.equals(request.serviceTypeId(), existing.getServiceType().getId())
                && Objects.equals(request.startTime(), existing.getStartTime())
                && vehicleMatches;

        if (!payloadMatches) {
            throw new DomainValidationException(
                    "IDEMPOTENCY_KEY_PAYLOAD_MISMATCH",
                    "Idempotency-Key was already used with a different booking payload");
        }
        schedulerMetrics.recordBookingOutcome("idempotent_replay", existing.getDealership().getCode());
        log.info("booking_outcome=idempotent_replay appointmentId={} dealershipId={}",
                existing.getId(), existing.getDealership().getId());
        return schedulerMapper.toAppointmentResponse(existing);
    }

    private Vehicle resolveOrCreateVehicle(CreateAppointmentRequest request) {
        if (request.vehicleId() != null) {
            Vehicle vehicle = vehicleRepository.findById(request.vehicleId())
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "VEHICLE_NOT_FOUND", "Vehicle not found: " + request.vehicleId()));
            assertMatchingOwner(request.customerId(), vehicle);
            return vehicle;
        }
        if (request.vehicle() == null) {
            throw new DomainValidationException(
                    "INVALID_CUSTOMER_VEHICLE_INPUT",
                    "Either vehicleId or vehicle details must be provided");
        }

        String normalizedVin = normalizeVin(request.vehicle().vin());
        Optional<Vehicle> existingVehicle = vehicleRepository.findByVin(normalizedVin);
        if (existingVehicle.isPresent()) {
            assertMatchingOwner(request.customerId(), existingVehicle.get());
            return existingVehicle.get();
        }

        Customer customer = resolveOrCreateCustomer(request);
        return vehicleRepository.save(new Vehicle(
                customer,
                normalizedVin,
                request.vehicle().make().trim(),
                request.vehicle().model().trim(),
                request.vehicle().modelYear()));
    }

    private Customer resolveOrCreateCustomer(CreateAppointmentRequest request) {
        if (request.customerId() != null) {
            return customerRepository.findById(request.customerId())
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "CUSTOMER_NOT_FOUND", "Customer not found: " + request.customerId()));
        }
        if (request.customer() == null) {
            throw new DomainValidationException(
                    "INVALID_CUSTOMER_VEHICLE_INPUT",
                    "Either customerId or customer details must be provided for a new vehicle");
        }
        String normalizedEmail = request.customer().email().trim().toLowerCase(Locale.ROOT);
        return customerRepository.findByEmailIgnoreCase(normalizedEmail)
                .orElseGet(() -> customerRepository.save(new Customer(
                        request.customer().fullName().trim(),
                        normalizedEmail,
                        normalizeBlankToNull(request.customer().phone()))));
    }

    private void assertMatchingOwner(@Nullable Long requestedCustomerId, Vehicle vehicle) {
        if (requestedCustomerId != null && !requestedCustomerId.equals(vehicle.getCustomer().getId())) {
            throw new DomainValidationException(
                    "INVALID_CUSTOMER_VEHICLE_INPUT",
                    "Vehicle does not belong to the specified customer");
        }
    }

    private ResourceAllocator.Allocation allocateOrRecordConflict(
            ServiceType serviceType,
            List<ServiceBay> candidateBays,
            Set<Long> busyBayIds,
            List<Technician> candidateTechnicians,
            Set<Long> busyTechnicianIds,
            Dealership dealership,
            Long vehicleId) {
        try {
            return resourceAllocator.allocate(
                    serviceType, candidateBays, busyBayIds, candidateTechnicians, busyTechnicianIds);
        } catch (ResourceConflictException ex) {
            if ("NO_COMPATIBLE_BAY_AVAILABLE".equals(ex.errorCode())) {
                schedulerMetrics.recordConflict("no_bay");
            } else if ("NO_QUALIFIED_TECHNICIAN_AVAILABLE".equals(ex.errorCode())) {
                schedulerMetrics.recordConflict("no_technician");
            }
            schedulerMetrics.recordBookingOutcome("conflict", dealership.getCode());
            log.info("booking_outcome=conflict reason={} dealershipId={} vehicleId={}",
                    ex.errorCode(), dealership.getId(), vehicleId);
            throw ex;
        }
    }

    private static String normalizeVin(String vin) {
        return vin.trim().toUpperCase(Locale.ROOT);
    }

    private static @Nullable String normalizeBlankToNull(@Nullable String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
