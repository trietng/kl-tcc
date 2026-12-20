package com.trietng.scheduler.api.mapper;

import com.trietng.scheduler.api.dto.AppointmentResponse;
import com.trietng.scheduler.api.dto.DealershipResponse;
import com.trietng.scheduler.api.dto.ServiceTypeResponse;
import com.trietng.scheduler.domain.Appointment;
import com.trietng.scheduler.domain.Dealership;
import com.trietng.scheduler.domain.ServiceBay;
import com.trietng.scheduler.domain.ServiceType;
import com.trietng.scheduler.domain.Technician;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingConstants;
import org.mapstruct.ReportingPolicy;

import java.util.List;

/**
 * Compile-time MapStruct mapper isolating the HTTP DTO contract from JPA entities.
 */
@Mapper(
        componentModel = MappingConstants.ComponentModel.SPRING,
        unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface SchedulerMapper {

    @Mapping(target = "dealershipId", source = "dealership.id")
    @Mapping(target = "dealershipCode", source = "dealership.code")
    @Mapping(target = "customerId", source = "customer.id")
    @Mapping(target = "customerName", source = "customer.fullName")
    @Mapping(target = "vehicleId", source = "vehicle.id")
    @Mapping(target = "vin", source = "vehicle.vin")
    @Mapping(target = "serviceTypeId", source = "serviceType.id")
    @Mapping(target = "serviceTypeCode", source = "serviceType.code")
    @Mapping(target = "serviceBayId", source = "serviceBay.id")
    @Mapping(target = "bayNumber", source = "serviceBay.bayNumber")
    @Mapping(target = "bayType", source = "serviceBay.bayType")
    @Mapping(target = "technicianId", source = "technician.id")
    @Mapping(target = "technicianName", source = "technician.fullName")
    AppointmentResponse toAppointmentResponse(Appointment appointment);

    ServiceTypeResponse toServiceTypeResponse(ServiceType serviceType);

    DealershipResponse.ServiceBaySummary toServiceBaySummary(ServiceBay bay);

    DealershipResponse.TechnicianSummary toTechnicianSummary(Technician technician);

    @Mapping(target = "bays", source = "bays")
    @Mapping(target = "technicians", source = "technicians")
    DealershipResponse toDealershipResponse(
            Dealership dealership,
            List<ServiceBay> bays,
            List<Technician> technicians);
}
