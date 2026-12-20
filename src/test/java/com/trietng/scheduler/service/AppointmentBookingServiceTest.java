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
import com.trietng.scheduler.domain.QualificationCode;
import com.trietng.scheduler.domain.ServiceBay;
import com.trietng.scheduler.domain.ServiceType;
import com.trietng.scheduler.domain.Technician;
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
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AppointmentBookingServiceTest {

    private static final Instant NOW = Instant.parse("2027-01-10T08:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final Instant START_TIME = Instant.parse("2027-01-15T14:00:00Z"); // 09:00 EST
    private static final Instant END_TIME = Instant.parse("2027-01-15T15:00:00Z");   // 10:00 EST

    @Mock
    private DealershipRepository dealershipRepository;
    @Mock
    private ServiceTypeRepository serviceTypeRepository;
    @Mock
    private ServiceBayRepository serviceBayRepository;
    @Mock
    private TechnicianRepository technicianRepository;
    @Mock
    private CustomerRepository customerRepository;
    @Mock
    private VehicleRepository vehicleRepository;
    @Mock
    private AppointmentRepository appointmentRepository;

    private SimpleMeterRegistry meterRegistry;
    private AppointmentBookingService bookingService;

    private Dealership dealership;
    private ServiceType serviceType;
    private ServiceBay standardBay;
    private ServiceBay heavyDutyBay;
    private Technician generalistTech;
    private Technician specialistTech;
    private Customer customer;
    private Vehicle vehicle;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        SchedulerMetrics metrics = new SchedulerMetrics(meterRegistry);
        SchedulerMapper mapper = Mappers.getMapper(SchedulerMapper.class);

        bookingService = new AppointmentBookingService(
                dealershipRepository,
                serviceTypeRepository,
                serviceBayRepository,
                technicianRepository,
                customerRepository,
                vehicleRepository,
                appointmentRepository,
                mapper,
                metrics,
                FIXED_CLOCK);

        dealership = new Dealership(
                1L, "NYC-01", "Downtown Motors", "America/New_York",
                LocalTime.of(8, 0), LocalTime.of(18, 0));
        serviceType = new ServiceType(
                10L, "OIL_CHANGE", "Oil Change", 60,
                QualificationCode.GENERAL_MECHANIC, BayType.STANDARD);
        standardBay = new ServiceBay(100L, dealership, "BAY-1", BayType.STANDARD, true);
        heavyDutyBay = new ServiceBay(101L, dealership, "BAY-2", BayType.HEAVY_DUTY, true);
        generalistTech = new Technician(
                200L, dealership, "EMP-1", "General Tech", true,
                Set.of(QualificationCode.GENERAL_MECHANIC));
        specialistTech = new Technician(
                201L, dealership, "EMP-2", "Specialist Tech", true,
                Set.of(QualificationCode.GENERAL_MECHANIC, QualificationCode.EV_HIGH_VOLTAGE));
        customer = new Customer(300L, "Ada Lovelace", "ada@example.com", "+1-555-0100");
        vehicle = new Vehicle(400L, customer, "1HGCM82633A123456", "Honda", "Accord", 2024);
    }

    @Test
    void booksAppointmentAcquiringLocksInCanonicalOrderAndUsingScarcityAllocation() {
        CreateAppointmentRequest request = new CreateAppointmentRequest(
                1L, 10L, START_TIME, 300L, 400L, null, null);

        when(appointmentRepository.findByIdempotencyKey("idem-1")).thenReturn(Optional.empty());
        when(dealershipRepository.findById(1L)).thenReturn(Optional.of(dealership));
        when(serviceTypeRepository.findById(10L)).thenReturn(Optional.of(serviceType));
        when(vehicleRepository.findById(400L)).thenReturn(Optional.of(vehicle));
        when(vehicleRepository.findByIdForUpdate(400L)).thenReturn(Optional.of(vehicle));
        when(appointmentRepository.existsOverlappingForVehicle(
                400L, AppointmentStatus.CONFIRMED, START_TIME, END_TIME)).thenReturn(false);
        when(serviceBayRepository.findActiveCompatibleForUpdate(
                1L, BayType.compatibleTypesFor(BayType.STANDARD)))
                .thenReturn(List.of(heavyDutyBay, standardBay));
        when(technicianRepository.findActiveQualifiedForUpdate(
                1L, QualificationCode.GENERAL_MECHANIC))
                .thenReturn(List.of(specialistTech, generalistTech));
        when(appointmentRepository.findOverlappingByDealership(
                1L, AppointmentStatus.CONFIRMED, START_TIME, END_TIME))
                .thenReturn(List.of());
        when(appointmentRepository.saveAndFlush(any(Appointment.class)))
                .thenAnswer(inv -> {
                    Appointment a = inv.getArgument(0);
                    return new Appointment(
                            900L, a.getDealership(), a.getCustomer(), a.getVehicle(),
                            a.getServiceType(), a.getServiceBay(), a.getTechnician(),
                            a.getStartTime(), a.getEndTime(), a.getStatus(),
                            a.getIdempotencyKey(), 0L, a.getCreatedAt(), a.getUpdatedAt());
                });

        AppointmentResponse response = bookingService.bookAppointment(request, "idem-1");

        // Canonical lock order: vehicle -> existsOverlappingForVehicle -> service_bays -> technicians
        InOrder order = inOrder(vehicleRepository, appointmentRepository, serviceBayRepository, technicianRepository);
        order.verify(vehicleRepository).findByIdForUpdate(400L);
        order.verify(appointmentRepository).existsOverlappingForVehicle(
                400L, AppointmentStatus.CONFIRMED, START_TIME, END_TIME);
        order.verify(serviceBayRepository).findActiveCompatibleForUpdate(
                1L, BayType.compatibleTypesFor(BayType.STANDARD));
        order.verify(technicianRepository).findActiveQualifiedForUpdate(
                1L, QualificationCode.GENERAL_MECHANIC);
        order.verify(appointmentRepository).findOverlappingByDealership(
                1L, AppointmentStatus.CONFIRMED, START_TIME, END_TIME);
        order.verify(appointmentRepository).saveAndFlush(any(Appointment.class));

        // Scarcity allocation picks STANDARD over HEAVY_DUTY and fewer-qualification tech
        assertThat(response.id()).isEqualTo(900L);
        assertThat(response.serviceBayId()).isEqualTo(100L);
        assertThat(response.technicianId()).isEqualTo(200L);
        assertThat(response.startTime()).isEqualTo(START_TIME);
        assertThat(response.endTime()).isEqualTo(END_TIME);
        assertThat(response.status()).isEqualTo(AppointmentStatus.CONFIRMED);
        assertThat(response.version()).isEqualTo(0L);

        assertThat(meterRegistry.get(SchedulerMetrics.BOOKING_REQUESTS_TOTAL)
                .tag("outcome", "confirmed")
                .tag("dealership_code", "NYC-01")
                .counter().count()).isEqualTo(1.0);
        assertThat(meterRegistry.get(SchedulerMetrics.ALLOCATION_DURATION).timer().count())
                .isEqualTo(1L);
    }

    @Test
    void returnsExistingAppointmentOnMatchingIdempotencyKeyReplayWithoutReallocating() {
        Appointment existing = new Appointment(
                777L, dealership, customer, vehicle, serviceType, standardBay, generalistTech,
                START_TIME, END_TIME, AppointmentStatus.CONFIRMED, "idem-replay", 0L, NOW, NOW);
        CreateAppointmentRequest request = new CreateAppointmentRequest(
                1L, 10L, START_TIME, null, null, null,
                new CreateAppointmentRequest.VehicleInput("1hgcm82633a123456", "Honda", "Accord", 2024));

        when(appointmentRepository.findByIdempotencyKey("idem-replay")).thenReturn(Optional.of(existing));

        AppointmentResponse response = bookingService.bookAppointment(request, "idem-replay");

        assertThat(response.id()).isEqualTo(777L);
        verifyNoInteractions(dealershipRepository, serviceTypeRepository, vehicleRepository,
                serviceBayRepository, technicianRepository, customerRepository);
        assertThat(meterRegistry.get(SchedulerMetrics.BOOKING_REQUESTS_TOTAL)
                .tag("outcome", "idempotent_replay")
                .tag("dealership_code", "NYC-01")
                .counter().count()).isEqualTo(1.0);
    }

    @Test
    void throwsOnIdempotencyKeyPayloadMismatch() {
        Appointment existing = new Appointment(
                777L, dealership, customer, vehicle, serviceType, standardBay, generalistTech,
                START_TIME, END_TIME, AppointmentStatus.CONFIRMED, "idem-mismatch", 0L, NOW, NOW);
        CreateAppointmentRequest differentTimeRequest = new CreateAppointmentRequest(
                1L, 10L, START_TIME.plusSeconds(1800), null, 400L, null, null);

        when(appointmentRepository.findByIdempotencyKey("idem-mismatch")).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> bookingService.bookAppointment(differentTimeRequest, "idem-mismatch"))
                .isInstanceOf(DomainValidationException.class)
                .hasFieldOrPropertyWithValue("errorCode", "IDEMPOTENCY_KEY_PAYLOAD_MISMATCH");
    }

    @Test
    void treatsBlankIdempotencyKeyAsNull() {
        CreateAppointmentRequest request = new CreateAppointmentRequest(
                1L, 10L, START_TIME, null, 400L, null, null);
        when(dealershipRepository.findById(1L)).thenReturn(Optional.of(dealership));
        when(serviceTypeRepository.findById(10L)).thenReturn(Optional.of(serviceType));
        when(vehicleRepository.findById(400L)).thenReturn(Optional.of(vehicle));
        when(vehicleRepository.findByIdForUpdate(400L)).thenReturn(Optional.of(vehicle));
        when(appointmentRepository.existsOverlappingForVehicle(
                400L, AppointmentStatus.CONFIRMED, START_TIME, END_TIME)).thenReturn(false);
        when(serviceBayRepository.findActiveCompatibleForUpdate(eq(1L), any()))
                .thenReturn(List.of(standardBay));
        when(technicianRepository.findActiveQualifiedForUpdate(eq(1L), any()))
                .thenReturn(List.of(generalistTech));
        when(appointmentRepository.findOverlappingByDealership(eq(1L), eq(AppointmentStatus.CONFIRMED), any(), any()))
                .thenReturn(List.of());
        when(appointmentRepository.saveAndFlush(any(Appointment.class)))
                .thenAnswer(inv -> {
                    Appointment a = inv.getArgument(0);
                    return new Appointment(
                            901L, a.getDealership(), a.getCustomer(), a.getVehicle(),
                            a.getServiceType(), a.getServiceBay(), a.getTechnician(),
                            a.getStartTime(), a.getEndTime(), a.getStatus(),
                            a.getIdempotencyKey(), 0L, a.getCreatedAt(), a.getUpdatedAt());
                });

        bookingService.bookAppointment(request, "   ");

        verify(appointmentRepository, never()).findByIdempotencyKey(any());
        ArgumentCaptor<Appointment> captor = ArgumentCaptor.forClass(Appointment.class);
        verify(appointmentRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getIdempotencyKey()).isNull();
    }

    @Test
    void rejectsStartTimeInPast() {
        CreateAppointmentRequest request = new CreateAppointmentRequest(
                1L, 10L, NOW.minusSeconds(60), null, 400L, null, null);
        when(dealershipRepository.findById(1L)).thenReturn(Optional.of(dealership));
        when(serviceTypeRepository.findById(10L)).thenReturn(Optional.of(serviceType));

        assertThatThrownBy(() -> bookingService.bookAppointment(request, null))
                .isInstanceOf(DomainValidationException.class)
                .hasFieldOrPropertyWithValue("errorCode", "START_TIME_IN_PAST");
    }

    @Test
    void rejectsAppointmentOutsideDealershipOperatingHours() {
        // 22:30Z = 17:30 EST; 60-min service ends at 18:30 EST (after 18:00 close)
        Instant tooLate = Instant.parse("2027-01-15T22:30:00Z");
        CreateAppointmentRequest request = new CreateAppointmentRequest(
                1L, 10L, tooLate, null, 400L, null, null);
        when(dealershipRepository.findById(1L)).thenReturn(Optional.of(dealership));
        when(serviceTypeRepository.findById(10L)).thenReturn(Optional.of(serviceType));

        assertThatThrownBy(() -> bookingService.bookAppointment(request, null))
                .isInstanceOf(DomainValidationException.class)
                .hasFieldOrPropertyWithValue("errorCode", "OUTSIDE_OPERATING_HOURS");
    }

    @Test
    void createsNewCustomerAndVehicleWithNormalizedVinAndEmail() {
        CreateAppointmentRequest request = new CreateAppointmentRequest(
                1L, 10L, START_TIME, null, null,
                new CreateAppointmentRequest.CustomerInput("Grace Hopper", "Grace@Example.COM ", " +1-555-0200 "),
                new CreateAppointmentRequest.VehicleInput(" wba3b1c50df123456 ", "BMW", "328i", 2022));

        Customer savedCustomer = new Customer(301L, "Grace Hopper", "grace@example.com", "+1-555-0200");
        Vehicle savedVehicle = new Vehicle(401L, savedCustomer, "WBA3B1C50DF123456", "BMW", "328i", 2022);

        when(dealershipRepository.findById(1L)).thenReturn(Optional.of(dealership));
        when(serviceTypeRepository.findById(10L)).thenReturn(Optional.of(serviceType));
        when(vehicleRepository.findByVin("WBA3B1C50DF123456")).thenReturn(Optional.empty());
        when(customerRepository.findByEmailIgnoreCase("grace@example.com")).thenReturn(Optional.empty());
        when(customerRepository.save(any(Customer.class))).thenReturn(savedCustomer);
        when(vehicleRepository.save(any(Vehicle.class))).thenReturn(savedVehicle);
        when(vehicleRepository.findByIdForUpdate(401L)).thenReturn(Optional.of(savedVehicle));
        when(appointmentRepository.existsOverlappingForVehicle(
                401L, AppointmentStatus.CONFIRMED, START_TIME, END_TIME)).thenReturn(false);
        when(serviceBayRepository.findActiveCompatibleForUpdate(eq(1L), any()))
                .thenReturn(List.of(standardBay));
        when(technicianRepository.findActiveQualifiedForUpdate(eq(1L), any()))
                .thenReturn(List.of(generalistTech));
        when(appointmentRepository.findOverlappingByDealership(eq(1L), eq(AppointmentStatus.CONFIRMED), any(), any()))
                .thenReturn(List.of());
        when(appointmentRepository.saveAndFlush(any(Appointment.class)))
                .thenAnswer(inv -> {
                    Appointment a = inv.getArgument(0);
                    return new Appointment(
                            902L, a.getDealership(), a.getCustomer(), a.getVehicle(),
                            a.getServiceType(), a.getServiceBay(), a.getTechnician(),
                            a.getStartTime(), a.getEndTime(), a.getStatus(),
                            a.getIdempotencyKey(), 0L, a.getCreatedAt(), a.getUpdatedAt());
                });

        AppointmentResponse response = bookingService.bookAppointment(request, null);

        assertThat(response.customerId()).isEqualTo(301L);
        assertThat(response.vehicleId()).isEqualTo(401L);
        assertThat(response.vin()).isEqualTo("WBA3B1C50DF123456");

        ArgumentCaptor<Vehicle> vehicleCaptor = ArgumentCaptor.forClass(Vehicle.class);
        verify(vehicleRepository).save(vehicleCaptor.capture());
        assertThat(vehicleCaptor.getValue().getVin()).isEqualTo("WBA3B1C50DF123456");
    }

    @Test
    void rejectsWhenCustomerIdMismatchesExistingVehicleOwner() {
        CreateAppointmentRequest request = new CreateAppointmentRequest(
                1L, 10L, START_TIME, 999L, 400L, null, null);
        when(dealershipRepository.findById(1L)).thenReturn(Optional.of(dealership));
        when(serviceTypeRepository.findById(10L)).thenReturn(Optional.of(serviceType));
        when(vehicleRepository.findById(400L)).thenReturn(Optional.of(vehicle));

        assertThatThrownBy(() -> bookingService.bookAppointment(request, null))
                .isInstanceOf(DomainValidationException.class)
                .hasFieldOrPropertyWithValue("errorCode", "INVALID_CUSTOMER_VEHICLE_INPUT");
    }

    @Test
    void rejectsWhenNeitherVehicleIdNorVehicleProvided() {
        CreateAppointmentRequest request = new CreateAppointmentRequest(
                1L, 10L, START_TIME, 300L, null, null, null);
        when(dealershipRepository.findById(1L)).thenReturn(Optional.of(dealership));
        when(serviceTypeRepository.findById(10L)).thenReturn(Optional.of(serviceType));

        assertThatThrownBy(() -> bookingService.bookAppointment(request, null))
                .isInstanceOf(DomainValidationException.class)
                .hasFieldOrPropertyWithValue("errorCode", "INVALID_CUSTOMER_VEHICLE_INPUT");
    }

    @Test
    void throwsVehicleAlreadyBookedAndRecordsConflictMetrics() {
        CreateAppointmentRequest request = new CreateAppointmentRequest(
                1L, 10L, START_TIME, null, 400L, null, null);
        when(dealershipRepository.findById(1L)).thenReturn(Optional.of(dealership));
        when(serviceTypeRepository.findById(10L)).thenReturn(Optional.of(serviceType));
        when(vehicleRepository.findById(400L)).thenReturn(Optional.of(vehicle));
        when(vehicleRepository.findByIdForUpdate(400L)).thenReturn(Optional.of(vehicle));
        when(appointmentRepository.existsOverlappingForVehicle(
                400L, AppointmentStatus.CONFIRMED, START_TIME, END_TIME)).thenReturn(true);

        assertThatThrownBy(() -> bookingService.bookAppointment(request, null))
                .isInstanceOf(ResourceConflictException.class)
                .hasFieldOrPropertyWithValue("errorCode", "VEHICLE_ALREADY_BOOKED");

        verifyNoInteractions(serviceBayRepository, technicianRepository);
        assertThat(meterRegistry.get(SchedulerMetrics.BOOKING_CONFLICTS_TOTAL)
                .tag("reason", "vehicle_busy").counter().count()).isEqualTo(1.0);
        assertThat(meterRegistry.get(SchedulerMetrics.BOOKING_REQUESTS_TOTAL)
                .tag("outcome", "conflict").tag("dealership_code", "NYC-01").counter().count()).isEqualTo(1.0);
    }

    @Test
    void recordsNoBayConflictMetricWhenAllCompatibleBaysBusy() {
        CreateAppointmentRequest request = new CreateAppointmentRequest(
                1L, 10L, START_TIME, null, 400L, null, null);
        Appointment existing = new Appointment(
                50L, dealership, customer, vehicle, serviceType, standardBay, generalistTech,
                START_TIME, END_TIME, AppointmentStatus.CONFIRMED, null, 0L, NOW, NOW);

        when(dealershipRepository.findById(1L)).thenReturn(Optional.of(dealership));
        when(serviceTypeRepository.findById(10L)).thenReturn(Optional.of(serviceType));
        when(vehicleRepository.findById(400L)).thenReturn(Optional.of(vehicle));
        when(vehicleRepository.findByIdForUpdate(400L)).thenReturn(Optional.of(vehicle));
        when(appointmentRepository.existsOverlappingForVehicle(
                400L, AppointmentStatus.CONFIRMED, START_TIME, END_TIME)).thenReturn(false);
        when(serviceBayRepository.findActiveCompatibleForUpdate(eq(1L), any()))
                .thenReturn(List.of(standardBay));
        when(technicianRepository.findActiveQualifiedForUpdate(eq(1L), any()))
                .thenReturn(List.of(generalistTech, specialistTech));
        when(appointmentRepository.findOverlappingByDealership(eq(1L), eq(AppointmentStatus.CONFIRMED), any(), any()))
                .thenReturn(List.of(existing));

        assertThatThrownBy(() -> bookingService.bookAppointment(request, null))
                .isInstanceOf(ResourceConflictException.class)
                .hasFieldOrPropertyWithValue("errorCode", "NO_COMPATIBLE_BAY_AVAILABLE");

        assertThat(meterRegistry.get(SchedulerMetrics.BOOKING_CONFLICTS_TOTAL)
                .tag("reason", "no_bay").counter().count()).isEqualTo(1.0);
        assertThat(meterRegistry.get(SchedulerMetrics.BOOKING_REQUESTS_TOTAL)
                .tag("outcome", "conflict").tag("dealership_code", "NYC-01").counter().count()).isEqualTo(1.0);
    }

    @Test
    void recordsNoTechnicianConflictMetricWhenAllQualifiedTechniciansBusy() {
        CreateAppointmentRequest request = new CreateAppointmentRequest(
                1L, 10L, START_TIME, null, 400L, null, null);
        Appointment existing = new Appointment(
                50L, dealership, customer, vehicle, serviceType, standardBay, generalistTech,
                START_TIME, END_TIME, AppointmentStatus.CONFIRMED, null, 0L, NOW, NOW);

        when(dealershipRepository.findById(1L)).thenReturn(Optional.of(dealership));
        when(serviceTypeRepository.findById(10L)).thenReturn(Optional.of(serviceType));
        when(vehicleRepository.findById(400L)).thenReturn(Optional.of(vehicle));
        when(vehicleRepository.findByIdForUpdate(400L)).thenReturn(Optional.of(vehicle));
        when(appointmentRepository.existsOverlappingForVehicle(
                400L, AppointmentStatus.CONFIRMED, START_TIME, END_TIME)).thenReturn(false);
        when(serviceBayRepository.findActiveCompatibleForUpdate(eq(1L), any()))
                .thenReturn(List.of(standardBay, heavyDutyBay));
        when(technicianRepository.findActiveQualifiedForUpdate(eq(1L), any()))
                .thenReturn(List.of(generalistTech));
        when(appointmentRepository.findOverlappingByDealership(eq(1L), eq(AppointmentStatus.CONFIRMED), any(), any()))
                .thenReturn(List.of(existing));

        assertThatThrownBy(() -> bookingService.bookAppointment(request, null))
                .isInstanceOf(ResourceConflictException.class)
                .hasFieldOrPropertyWithValue("errorCode", "NO_QUALIFIED_TECHNICIAN_AVAILABLE");

        assertThat(meterRegistry.get(SchedulerMetrics.BOOKING_CONFLICTS_TOTAL)
                .tag("reason", "no_technician").counter().count()).isEqualTo(1.0);
        assertThat(meterRegistry.get(SchedulerMetrics.BOOKING_REQUESTS_TOTAL)
                .tag("outcome", "conflict").tag("dealership_code", "NYC-01").counter().count()).isEqualTo(1.0);
    }

    @Test
    void translatesDataIntegrityViolationIntoBookingConflictWithExclusionMetric() {
        CreateAppointmentRequest request = new CreateAppointmentRequest(
                1L, 10L, START_TIME, null, 400L, null, null);
        when(dealershipRepository.findById(1L)).thenReturn(Optional.of(dealership));
        when(serviceTypeRepository.findById(10L)).thenReturn(Optional.of(serviceType));
        when(vehicleRepository.findById(400L)).thenReturn(Optional.of(vehicle));
        when(vehicleRepository.findByIdForUpdate(400L)).thenReturn(Optional.of(vehicle));
        when(appointmentRepository.existsOverlappingForVehicle(
                400L, AppointmentStatus.CONFIRMED, START_TIME, END_TIME)).thenReturn(false);
        when(serviceBayRepository.findActiveCompatibleForUpdate(eq(1L), any()))
                .thenReturn(List.of(standardBay));
        when(technicianRepository.findActiveQualifiedForUpdate(eq(1L), any()))
                .thenReturn(List.of(generalistTech));
        when(appointmentRepository.findOverlappingByDealership(eq(1L), eq(AppointmentStatus.CONFIRMED), any(), any()))
                .thenReturn(List.of());
        when(appointmentRepository.saveAndFlush(any(Appointment.class)))
                .thenThrow(new DataIntegrityViolationException("excl_bay_time"));

        assertThatThrownBy(() -> bookingService.bookAppointment(request, null))
                .isInstanceOf(ResourceConflictException.class)
                .hasFieldOrPropertyWithValue("errorCode", "BOOKING_CONFLICT")
                .hasCauseInstanceOf(DataIntegrityViolationException.class);

        assertThat(meterRegistry.get(SchedulerMetrics.BOOKING_CONFLICTS_TOTAL)
                .tag("reason", "exclusion_violation").counter().count()).isEqualTo(1.0);
        assertThat(meterRegistry.get(SchedulerMetrics.BOOKING_REQUESTS_TOTAL)
                .tag("outcome", "conflict").tag("dealership_code", "NYC-01").counter().count()).isEqualTo(1.0);
    }

    @Test
    void getsAppointmentOrThrowsNotFound() {
        Appointment existing = new Appointment(
                77L, dealership, customer, vehicle, serviceType, standardBay, generalistTech,
                START_TIME, END_TIME, AppointmentStatus.CONFIRMED, null, 1L, NOW, NOW);
        when(appointmentRepository.findById(77L)).thenReturn(Optional.of(existing));
        when(appointmentRepository.findById(999L)).thenReturn(Optional.empty());

        AppointmentResponse found = bookingService.getAppointment(77L);
        assertThat(found.id()).isEqualTo(77L);
        assertThat(found.version()).isEqualTo(1L);

        assertThatThrownBy(() -> bookingService.getAppointment(999L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasFieldOrPropertyWithValue("errorCode", "APPOINTMENT_NOT_FOUND");
    }

    @Test
    @SuppressWarnings("unchecked")
    void listsAppointmentsUsingSpecificationAndAscendingStartTimeSort() {
        Appointment existing = new Appointment(
                77L, dealership, customer, vehicle, serviceType, standardBay, generalistTech,
                START_TIME, END_TIME, AppointmentStatus.CONFIRMED, null, 0L, NOW, NOW);
        when(dealershipRepository.findById(1L)).thenReturn(Optional.of(dealership));
        when(appointmentRepository.findAll(any(Specification.class), any(Sort.class)))
                .thenReturn(List.of(existing));

        List<AppointmentResponse> results = bookingService.listAppointments(
                1L, LocalDate.of(2027, 1, 15), "1hgcm82633a123456", AppointmentStatus.CONFIRMED);

        assertThat(results).hasSize(1);
        assertThat(results.get(0).id()).isEqualTo(77L);

        ArgumentCaptor<Sort> sortCaptor = ArgumentCaptor.forClass(Sort.class);
        verify(appointmentRepository).findAll(any(Specification.class), sortCaptor.capture());
        assertThat(sortCaptor.getValue().getOrderFor("startTime").getDirection()).isEqualTo(Sort.Direction.ASC);
        assertThat(sortCaptor.getValue().getOrderFor("id").getDirection()).isEqualTo(Sort.Direction.ASC);
    }

    @Test
    void cancelsAppointmentWhenExpectedVersionMatchesAndFlushes() {
        Appointment existing = new Appointment(
                77L, dealership, customer, vehicle, serviceType, standardBay, generalistTech,
                START_TIME, END_TIME, AppointmentStatus.CONFIRMED, null, 2L, NOW, NOW);
        when(appointmentRepository.findById(77L)).thenReturn(Optional.of(existing));
        when(appointmentRepository.saveAndFlush(existing)).thenAnswer(inv -> {
            Appointment a = inv.getArgument(0);
            return new Appointment(
                    a.getId(), a.getDealership(), a.getCustomer(), a.getVehicle(),
                    a.getServiceType(), a.getServiceBay(), a.getTechnician(),
                    a.getStartTime(), a.getEndTime(), a.getStatus(),
                    a.getIdempotencyKey(), a.getVersion() + 1, a.getCreatedAt(), a.getUpdatedAt());
        });

        AppointmentResponse cancelled = bookingService.cancelAppointment(77L, 2L);

        assertThat(cancelled.status()).isEqualTo(AppointmentStatus.CANCELLED);
        assertThat(cancelled.version()).isEqualTo(3L);
        assertThat(cancelled.updatedAt()).isEqualTo(NOW);
        verify(appointmentRepository).saveAndFlush(existing);
    }

    @Test
    void cancelsAppointmentWhenExpectedVersionIsNull() {
        Appointment existing = new Appointment(
                77L, dealership, customer, vehicle, serviceType, standardBay, generalistTech,
                START_TIME, END_TIME, AppointmentStatus.CONFIRMED, null, 0L, NOW, NOW);
        when(appointmentRepository.findById(77L)).thenReturn(Optional.of(existing));
        when(appointmentRepository.saveAndFlush(existing)).thenReturn(existing);

        AppointmentResponse cancelled = bookingService.cancelAppointment(77L, null);

        assertThat(cancelled.status()).isEqualTo(AppointmentStatus.CANCELLED);
        verify(appointmentRepository).saveAndFlush(existing);
    }

    @Test
    void rejectsCancellationWhenExpectedVersionDoesNotMatch() {
        Appointment existing = new Appointment(
                77L, dealership, customer, vehicle, serviceType, standardBay, generalistTech,
                START_TIME, END_TIME, AppointmentStatus.CONFIRMED, null, 2L, NOW, NOW);
        when(appointmentRepository.findById(77L)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> bookingService.cancelAppointment(77L, 1L))
                .isInstanceOf(PreconditionFailedException.class)
                .hasFieldOrPropertyWithValue("errorCode", "ETAG_MISMATCH");

        verify(appointmentRepository, never()).saveAndFlush(any());
    }

    @Test
    void rejectsCancellationWhenAlreadyCancelled() {
        Appointment existing = new Appointment(
                77L, dealership, customer, vehicle, serviceType, standardBay, generalistTech,
                START_TIME, END_TIME, AppointmentStatus.CANCELLED, null, 3L, NOW, NOW);
        when(appointmentRepository.findById(77L)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> bookingService.cancelAppointment(77L, 3L))
                .isInstanceOf(ResourceConflictException.class)
                .hasFieldOrPropertyWithValue("errorCode", "APPOINTMENT_ALREADY_CANCELLED");

        verify(appointmentRepository, never()).saveAndFlush(any());
    }

    @Test
    void rejectsCancellationWhenAppointmentNotFound() {
        when(appointmentRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> bookingService.cancelAppointment(999L, null))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasFieldOrPropertyWithValue("errorCode", "APPOINTMENT_NOT_FOUND");
    }
}
