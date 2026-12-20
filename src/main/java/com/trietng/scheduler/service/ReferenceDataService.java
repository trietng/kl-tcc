package com.trietng.scheduler.service;

import com.trietng.scheduler.api.dto.DealershipResponse;
import com.trietng.scheduler.api.dto.ServiceTypeResponse;
import com.trietng.scheduler.api.mapper.SchedulerMapper;
import com.trietng.scheduler.domain.Dealership;
import com.trietng.scheduler.domain.ServiceBay;
import com.trietng.scheduler.domain.Technician;
import com.trietng.scheduler.repository.DealershipRepository;
import com.trietng.scheduler.repository.ServiceBayRepository;
import com.trietng.scheduler.repository.ServiceTypeRepository;
import com.trietng.scheduler.repository.TechnicianRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

/**
 * Read-only reference data service for dealerships, workshop resources, and service types.
 */
@Service
@Transactional(readOnly = true)
public class ReferenceDataService {

    private final DealershipRepository dealershipRepository;
    private final ServiceBayRepository serviceBayRepository;
    private final TechnicianRepository technicianRepository;
    private final ServiceTypeRepository serviceTypeRepository;
    private final SchedulerMapper schedulerMapper;

    public ReferenceDataService(
            DealershipRepository dealershipRepository,
            ServiceBayRepository serviceBayRepository,
            TechnicianRepository technicianRepository,
            ServiceTypeRepository serviceTypeRepository,
            SchedulerMapper schedulerMapper) {
        this.dealershipRepository = Objects.requireNonNull(dealershipRepository, "dealershipRepository must not be null");
        this.serviceBayRepository = Objects.requireNonNull(serviceBayRepository, "serviceBayRepository must not be null");
        this.technicianRepository = Objects.requireNonNull(technicianRepository, "technicianRepository must not be null");
        this.serviceTypeRepository = Objects.requireNonNull(serviceTypeRepository, "serviceTypeRepository must not be null");
        this.schedulerMapper = Objects.requireNonNull(schedulerMapper, "schedulerMapper must not be null");
    }

    public List<DealershipResponse> listDealerships() {
        List<Dealership> dealerships = dealershipRepository.findAllByOrderByIdAsc();
        return dealerships.stream()
                .map(dealership -> {
                    List<ServiceBay> bays = serviceBayRepository.findByDealershipIdOrderByIdAsc(dealership.getId());
                    List<Technician> technicians = technicianRepository.findByDealershipIdOrderByIdAsc(dealership.getId());
                    return schedulerMapper.toDealershipResponse(dealership, bays, technicians);
                })
                .toList();
    }

    public List<ServiceTypeResponse> listServiceTypes() {
        return serviceTypeRepository.findAllByOrderByIdAsc().stream()
                .map(schedulerMapper::toServiceTypeResponse)
                .toList();
    }
}
