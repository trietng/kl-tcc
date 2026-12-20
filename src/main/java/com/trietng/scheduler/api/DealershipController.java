package com.trietng.scheduler.api;

import com.trietng.scheduler.api.dto.DealershipResponse;
import com.trietng.scheduler.api.dto.ServiceTypeResponse;
import com.trietng.scheduler.service.ReferenceDataService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Reference Data", description = "Dealerships, service bays, technicians, and service catalog")
public class DealershipController {

    private final ReferenceDataService referenceDataService;

    public DealershipController(ReferenceDataService referenceDataService) {
        this.referenceDataService = referenceDataService;
    }

    @GetMapping("/dealerships")
    @Operation(summary = "List dealerships with their service bays and technicians")
    public List<DealershipResponse> listDealerships() {
        return referenceDataService.listDealerships();
    }

    @GetMapping("/service-types")
    @Operation(summary = "List available service types and their resource requirements")
    public List<ServiceTypeResponse> listServiceTypes() {
        return referenceDataService.listServiceTypes();
    }
}
