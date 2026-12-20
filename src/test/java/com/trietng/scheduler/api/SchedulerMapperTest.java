package com.trietng.scheduler.api;

import com.trietng.scheduler.api.dto.AppointmentResponse;
import com.trietng.scheduler.api.dto.DealershipResponse;
import com.trietng.scheduler.api.dto.ServiceTypeResponse;
import com.trietng.scheduler.api.mapper.SchedulerMapper;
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
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;

import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class SchedulerMapperTest {

    private final SchedulerMapper mapper = Mappers.getMapper(SchedulerMapper.class);

    @Test
    void mapsAppointmentToAppointmentResponse() {
        Dealership dealership = new Dealership(
                1L, "NYC-01", "Downtown Motors", "America/New_York",
                LocalTime.of(8, 0), LocalTime.of(18, 0));
        Customer customer = new Customer(10L, "Ada Lovelace", "ada@example.com", "+1-555-0100");
        Vehicle vehicle = new Vehicle(20L, customer, "1HGCM82633A123456", "Honda", "Accord", 2024);
        ServiceType serviceType = new ServiceType(
                30L, "EV_CHECK", "EV Battery Check", 90,
                QualificationCode.EV_HIGH_VOLTAGE, BayType.EV_EQUIPPED);
        ServiceBay bay = new ServiceBay(40L, dealership, "BAY-EV-1", BayType.EV_EQUIPPED, true);
        Technician technician = new Technician(
                50L, dealership, "EMP-07", "Grace Hopper", true,
                Set.of(QualificationCode.EV_HIGH_VOLTAGE, QualificationCode.GENERAL_MECHANIC));
        Instant start = Instant.parse("2027-01-15T14:00:00Z");
        Instant end = Instant.parse("2027-01-15T15:30:00Z");
        Instant created = Instant.parse("2027-01-10T09:00:00Z");
        Instant updated = Instant.parse("2027-01-10T10:00:00Z");

        Appointment appointment = new Appointment(
                99L, dealership, customer, vehicle, serviceType, bay, technician,
                start, end, AppointmentStatus.CONFIRMED, "idem-key-1", 2L, created, updated);

        AppointmentResponse response = mapper.toAppointmentResponse(appointment);

        assertThat(response.id()).isEqualTo(99L);
        assertThat(response.dealershipId()).isEqualTo(1L);
        assertThat(response.dealershipCode()).isEqualTo("NYC-01");
        assertThat(response.customerId()).isEqualTo(10L);
        assertThat(response.customerName()).isEqualTo("Ada Lovelace");
        assertThat(response.vehicleId()).isEqualTo(20L);
        assertThat(response.vin()).isEqualTo("1HGCM82633A123456");
        assertThat(response.serviceTypeId()).isEqualTo(30L);
        assertThat(response.serviceTypeCode()).isEqualTo("EV_CHECK");
        assertThat(response.serviceBayId()).isEqualTo(40L);
        assertThat(response.bayNumber()).isEqualTo("BAY-EV-1");
        assertThat(response.bayType()).isEqualTo(BayType.EV_EQUIPPED);
        assertThat(response.technicianId()).isEqualTo(50L);
        assertThat(response.technicianName()).isEqualTo("Grace Hopper");
        assertThat(response.startTime()).isEqualTo(start);
        assertThat(response.endTime()).isEqualTo(end);
        assertThat(response.status()).isEqualTo(AppointmentStatus.CONFIRMED);
        assertThat(response.version()).isEqualTo(2L);
        assertThat(response.createdAt()).isEqualTo(created);
        assertThat(response.updatedAt()).isEqualTo(updated);
    }

    @Test
    void mapsServiceTypeToServiceTypeResponse() {
        ServiceType serviceType = new ServiceType(
                3L, "OIL_CHANGE", "Oil Change", 60,
                QualificationCode.GENERAL_MECHANIC, BayType.STANDARD);

        ServiceTypeResponse response = mapper.toServiceTypeResponse(serviceType);

        assertThat(response.id()).isEqualTo(3L);
        assertThat(response.code()).isEqualTo("OIL_CHANGE");
        assertThat(response.name()).isEqualTo("Oil Change");
        assertThat(response.durationMinutes()).isEqualTo(60);
        assertThat(response.requiredQualification()).isEqualTo(QualificationCode.GENERAL_MECHANIC);
        assertThat(response.requiredBayType()).isEqualTo(BayType.STANDARD);
    }

    @Test
    void mapsServiceBayToSummary() {
        Dealership dealership = new Dealership(
                1L, "NYC-01", "Downtown Motors", "America/New_York",
                LocalTime.of(8, 0), LocalTime.of(18, 0));
        ServiceBay bay = new ServiceBay(4L, dealership, "BAY-1", BayType.HEAVY_DUTY, false);

        DealershipResponse.ServiceBaySummary summary = mapper.toServiceBaySummary(bay);

        assertThat(summary.id()).isEqualTo(4L);
        assertThat(summary.bayNumber()).isEqualTo("BAY-1");
        assertThat(summary.bayType()).isEqualTo(BayType.HEAVY_DUTY);
        assertThat(summary.active()).isFalse();
    }

    @Test
    void mapsTechnicianToSummary() {
        Dealership dealership = new Dealership(
                1L, "NYC-01", "Downtown Motors", "America/New_York",
                LocalTime.of(8, 0), LocalTime.of(18, 0));
        Set<QualificationCode> qualifications = Set.of(
                QualificationCode.MOT_TESTER, QualificationCode.BRAKE_SPECIALIST);
        Technician technician = new Technician(5L, dealership, "EMP-12", "Alan Turing", true, qualifications);

        DealershipResponse.TechnicianSummary summary = mapper.toTechnicianSummary(technician);

        assertThat(summary.id()).isEqualTo(5L);
        assertThat(summary.employeeCode()).isEqualTo("EMP-12");
        assertThat(summary.fullName()).isEqualTo("Alan Turing");
        assertThat(summary.active()).isTrue();
        assertThat(summary.qualifications()).containsExactlyInAnyOrderElementsOf(qualifications);
    }

    @Test
    void mapsDealershipWithResourcesToDealershipResponse() {
        Dealership dealership = new Dealership(
                1L, "LON-01", "Thames Auto", "Europe/London",
                LocalTime.of(8, 30), LocalTime.of(17, 30));
        ServiceBay bay = new ServiceBay(11L, dealership, "MOT-1", BayType.MOT_LANE, true);
        Technician tech = new Technician(
                21L, dealership, "TECH-01", "Katherine Johnson", true,
                Set.of(QualificationCode.MOT_TESTER));

        DealershipResponse response = mapper.toDealershipResponse(dealership, List.of(bay), List.of(tech));

        assertThat(response.id()).isEqualTo(1L);
        assertThat(response.code()).isEqualTo("LON-01");
        assertThat(response.name()).isEqualTo("Thames Auto");
        assertThat(response.timezone()).isEqualTo("Europe/London");
        assertThat(response.openTime()).isEqualTo(LocalTime.of(8, 30));
        assertThat(response.closeTime()).isEqualTo(LocalTime.of(17, 30));
        assertThat(response.bays()).containsExactly(
                new DealershipResponse.ServiceBaySummary(11L, "MOT-1", BayType.MOT_LANE, true));
        assertThat(response.technicians()).containsExactly(
                new DealershipResponse.TechnicianSummary(
                        21L, "TECH-01", "Katherine Johnson", true, Set.of(QualificationCode.MOT_TESTER)));
    }
}
