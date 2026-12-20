package com.trietng.scheduler.service;

import com.trietng.scheduler.api.dto.AvailabilityResponse;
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
import com.trietng.scheduler.domain.exception.ResourceNotFoundException;
import com.trietng.scheduler.repository.AppointmentRepository;
import com.trietng.scheduler.repository.DealershipRepository;
import com.trietng.scheduler.repository.ServiceBayRepository;
import com.trietng.scheduler.repository.ServiceTypeRepository;
import com.trietng.scheduler.repository.TechnicianRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AvailabilityServiceTest {

    private static final Instant NOW = Instant.parse("2027-01-10T08:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final LocalDate SERVICE_DATE = LocalDate.of(2027, 1, 15);

    @Mock
    private DealershipRepository dealershipRepository;
    @Mock
    private ServiceTypeRepository serviceTypeRepository;
    @Mock
    private ServiceBayRepository serviceBayRepository;
    @Mock
    private TechnicianRepository technicianRepository;
    @Mock
    private AppointmentRepository appointmentRepository;

    private SimpleMeterRegistry meterRegistry;
    private AvailabilityService availabilityService;

    private Dealership dealership;
    private ServiceType standardService;
    private ServiceBay standardBay;
    private ServiceBay heavyDutyBay;
    private Technician techA;
    private Technician techB;
    private Customer customer;
    private Vehicle vehicle;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        SchedulerMetrics metrics = new SchedulerMetrics(meterRegistry);
        availabilityService = new AvailabilityService(
                dealershipRepository,
                serviceTypeRepository,
                serviceBayRepository,
                technicianRepository,
                appointmentRepository,
                metrics,
                FIXED_CLOCK);

        dealership = new Dealership(
                1L, "NYC-01", "Downtown Motors", "America/New_York",
                LocalTime.of(8, 0), LocalTime.of(11, 0));
        standardService = new ServiceType(
                10L, "OIL_CHANGE", "Oil Change", 60,
                QualificationCode.GENERAL_MECHANIC, BayType.STANDARD);
        standardBay = new ServiceBay(100L, dealership, "BAY-1", BayType.STANDARD, true);
        heavyDutyBay = new ServiceBay(101L, dealership, "BAY-2", BayType.HEAVY_DUTY, true);
        techA = new Technician(
                200L, dealership, "EMP-1", "Tech One", true,
                Set.of(QualificationCode.GENERAL_MECHANIC));
        techB = new Technician(
                201L, dealership, "EMP-2", "Tech Two", true,
                Set.of(QualificationCode.GENERAL_MECHANIC, QualificationCode.BRAKE_SPECIALIST));
        customer = new Customer(300L, "Ada Lovelace", "ada@example.com", "+1-555-0100");
        vehicle = new Vehicle(400L, customer, "1HGCM82633A123456", "Honda", "Accord", 2024);
    }

    @Test
    void returnsSingleRequestedSlotRespectingHalfOpenBoundariesAndRecordsMetric() {
        Instant requestedStart = Instant.parse("2027-01-15T14:00:00Z"); // 09:00 EST
        Instant requestedEnd = Instant.parse("2027-01-15T15:00:00Z");   // 10:00 EST

        // Back-to-back appointment ending exactly at requestedStart must NOT overlap.
        Appointment adjacentBefore = appointment(
                1L, standardBay, techA,
                Instant.parse("2027-01-15T13:00:00Z"),
                requestedStart);
        // Overlapping appointment consumes heavyDutyBay and techB.
        Appointment overlapping = appointment(
                2L, heavyDutyBay, techB,
                Instant.parse("2027-01-15T14:30:00Z"),
                Instant.parse("2027-01-15T15:30:00Z"));

        when(dealershipRepository.findById(1L)).thenReturn(Optional.of(dealership));
        when(serviceTypeRepository.findById(10L)).thenReturn(Optional.of(standardService));
        when(serviceBayRepository.findByDealershipIdAndActiveTrueAndBayTypeInOrderByIdAsc(
                1L, BayType.compatibleTypesFor(BayType.STANDARD)))
                .thenReturn(List.of(standardBay, heavyDutyBay));
        when(technicianRepository.findActiveQualified(1L, QualificationCode.GENERAL_MECHANIC))
                .thenReturn(List.of(techA, techB));
        when(appointmentRepository.findOverlappingByDealership(
                1L, AppointmentStatus.CONFIRMED, requestedStart, requestedEnd))
                .thenReturn(List.of(adjacentBefore, overlapping));

        AvailabilityResponse response = availabilityService.findAvailability(
                1L, 10L, SERVICE_DATE, requestedStart);

        assertThat(response.dealershipId()).isEqualTo(1L);
        assertThat(response.dealershipCode()).isEqualTo("NYC-01");
        assertThat(response.timezone()).isEqualTo("America/New_York");
        assertThat(response.serviceTypeId()).isEqualTo(10L);
        assertThat(response.serviceTypeCode()).isEqualTo("OIL_CHANGE");
        assertThat(response.durationMinutes()).isEqualTo(60);
        assertThat(response.date()).isEqualTo(SERVICE_DATE);
        assertThat(response.slots()).containsExactly(
                new AvailabilityResponse.SlotAvailability(requestedStart, requestedEnd, 1, 1, true));
        assertThat(meterRegistry.get(SchedulerMetrics.AVAILABILITY_LOOKUP_DURATION).timer().count())
                .isEqualTo(1L);
    }

    @Test
    void slidesThirtyMinuteSlotsAcrossDealershipBusinessDayInLocalTimezone() {
        // America/New_York in January is UTC-5: 08:00-11:00 EST == 13:00Z-16:00Z.
        // With 60-min service & 30-min stride, candidates start at:
        // 13:00Z, 13:30Z, 14:00Z, 14:30Z, 15:00Z (5 slots).
        Instant dayStart = Instant.parse("2027-01-15T13:00:00Z");
        Instant dayEnd = Instant.parse("2027-01-15T16:00:00Z");

        // Block both bays during 14:00Z-15:00Z.
        Appointment block1 = appointment(
                1L, standardBay, techA,
                Instant.parse("2027-01-15T14:00:00Z"),
                Instant.parse("2027-01-15T15:00:00Z"));
        Appointment block2 = appointment(
                2L, heavyDutyBay, techB,
                Instant.parse("2027-01-15T14:00:00Z"),
                Instant.parse("2027-01-15T15:00:00Z"));

        when(dealershipRepository.findById(1L)).thenReturn(Optional.of(dealership));
        when(serviceTypeRepository.findById(10L)).thenReturn(Optional.of(standardService));
        when(serviceBayRepository.findByDealershipIdAndActiveTrueAndBayTypeInOrderByIdAsc(
                1L, BayType.compatibleTypesFor(BayType.STANDARD)))
                .thenReturn(List.of(standardBay, heavyDutyBay));
        when(technicianRepository.findActiveQualified(1L, QualificationCode.GENERAL_MECHANIC))
                .thenReturn(List.of(techA, techB));
        when(appointmentRepository.findOverlappingByDealership(
                1L, AppointmentStatus.CONFIRMED, dayStart, dayEnd))
                .thenReturn(List.of(block1, block2));

        AvailabilityResponse response = availabilityService.findAvailability(
                1L, 10L, SERVICE_DATE, null);

        assertThat(response.slots()).hasSize(5);
        // 13:00Z-14:00Z is adjacent to 14:00Z-15:00Z -> fully free (2 bays, 2 techs)
        assertThat(response.slots().get(0)).isEqualTo(
                new AvailabilityResponse.SlotAvailability(
                        Instant.parse("2027-01-15T13:00:00Z"),
                        Instant.parse("2027-01-15T14:00:00Z"),
                        2, 2, true));
        // 13:30Z-14:30Z overlaps 14:00Z-15:00Z -> 0 bays, 0 techs, not bookable
        assertThat(response.slots().get(1)).isEqualTo(
                new AvailabilityResponse.SlotAvailability(
                        Instant.parse("2027-01-15T13:30:00Z"),
                        Instant.parse("2027-01-15T14:30:00Z"),
                        0, 0, false));
        // 14:00Z-15:00Z blocked -> 0 bays, 0 techs
        assertThat(response.slots().get(2).bookable()).isFalse();
        // 14:30Z-15:30Z overlaps -> 0 bays, 0 techs
        assertThat(response.slots().get(3).bookable()).isFalse();
        // 15:00Z-16:00Z starts right when block ends -> fully free
        assertThat(response.slots().get(4)).isEqualTo(
                new AvailabilityResponse.SlotAvailability(
                        Instant.parse("2027-01-15T15:00:00Z"),
                        Instant.parse("2027-01-15T16:00:00Z"),
                        2, 2, true));

        // Queries overlapping appointments exactly once for the whole day window.
        verify(appointmentRepository).findOverlappingByDealership(
                eq(1L), eq(AppointmentStatus.CONFIRMED), eq(dayStart), eq(dayEnd));
    }

    @Test
    void marksRequestedSlotNotBookableWhenInPastOrOutsideOperatingHours() {
        Instant pastStart = NOW.minusSeconds(3600);
        when(dealershipRepository.findById(1L)).thenReturn(Optional.of(dealership));
        when(serviceTypeRepository.findById(10L)).thenReturn(Optional.of(standardService));
        when(serviceBayRepository.findByDealershipIdAndActiveTrueAndBayTypeInOrderByIdAsc(
                eq(1L), any()))
                .thenReturn(List.of(standardBay));
        when(technicianRepository.findActiveQualified(1L, QualificationCode.GENERAL_MECHANIC))
                .thenReturn(List.of(techA));
        when(appointmentRepository.findOverlappingByDealership(
                eq(1L), eq(AppointmentStatus.CONFIRMED), any(), any()))
                .thenReturn(List.of());

        AvailabilityResponse pastResponse = availabilityService.findAvailability(
                1L, 10L, LocalDate.of(2027, 1, 10), pastStart);
        assertThat(pastResponse.slots()).hasSize(1);
        assertThat(pastResponse.slots().get(0).bookable()).isFalse();

        // 15:30Z = 10:30 EST -> ends at 11:30 EST (after 11:00 close)
        Instant afterCloseStart = Instant.parse("2027-01-15T15:30:00Z");
        AvailabilityResponse outsideHoursResponse = availabilityService.findAvailability(
                1L, 10L, SERVICE_DATE, afterCloseStart);
        assertThat(outsideHoursResponse.slots()).hasSize(1);
        assertThat(outsideHoursResponse.slots().get(0).bookable()).isFalse();
    }

    @Test
    void marksSlotNotBookableWhenNoTechniciansAvailableEvenIfBaysFree() {
        Instant start = Instant.parse("2027-01-15T14:00:00Z");
        Instant end = Instant.parse("2027-01-15T15:00:00Z");
        Appointment busyTechOnly = appointment(1L, heavyDutyBay, techA, start, end);

        when(dealershipRepository.findById(1L)).thenReturn(Optional.of(dealership));
        when(serviceTypeRepository.findById(10L)).thenReturn(Optional.of(standardService));
        when(serviceBayRepository.findByDealershipIdAndActiveTrueAndBayTypeInOrderByIdAsc(
                eq(1L), any()))
                .thenReturn(List.of(standardBay, heavyDutyBay));
        when(technicianRepository.findActiveQualified(1L, QualificationCode.GENERAL_MECHANIC))
                .thenReturn(List.of(techA));
        when(appointmentRepository.findOverlappingByDealership(
                1L, AppointmentStatus.CONFIRMED, start, end))
                .thenReturn(List.of(busyTechOnly));

        AvailabilityResponse response = availabilityService.findAvailability(
                1L, 10L, SERVICE_DATE, start);

        assertThat(response.slots()).containsExactly(
                new AvailabilityResponse.SlotAvailability(start, end, 1, 0, false));
    }

    @Test
    void throwsWhenDealershipNotFoundAndStillRecordsDuration() {
        when(dealershipRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> availabilityService.findAvailability(999L, 10L, SERVICE_DATE, null))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasFieldOrPropertyWithValue("errorCode", "DEALERSHIP_NOT_FOUND");

        verifyNoInteractions(serviceTypeRepository, serviceBayRepository, technicianRepository, appointmentRepository);
        assertThat(meterRegistry.get(SchedulerMetrics.AVAILABILITY_LOOKUP_DURATION).timer().count())
                .isEqualTo(1L);
    }

    @Test
    void throwsWhenServiceTypeNotFound() {
        when(dealershipRepository.findById(1L)).thenReturn(Optional.of(dealership));
        when(serviceTypeRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> availabilityService.findAvailability(1L, 999L, SERVICE_DATE, null))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasFieldOrPropertyWithValue("errorCode", "SERVICE_TYPE_NOT_FOUND");
    }

    private Appointment appointment(
            Long id, ServiceBay bay, Technician tech, Instant start, Instant end) {
        return new Appointment(
                id, dealership, customer, vehicle, standardService, bay, tech,
                start, end, AppointmentStatus.CONFIRMED, null, 0L, NOW, NOW);
    }
}
