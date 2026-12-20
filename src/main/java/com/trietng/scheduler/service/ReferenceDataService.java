package com.trietng.scheduler.service;

import com.trietng.scheduler.api.dto.DealershipResponse;
import com.trietng.scheduler.api.dto.ServiceTypeResponse;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Read-only reference data service. Implemented in Wave 2A.
 */
@Service
public class ReferenceDataService {

    public List<DealershipResponse> listDealerships() {
        throw new UnsupportedOperationException("Implement in Wave 2A");
    }

    public List<ServiceTypeResponse> listServiceTypes() {
        throw new UnsupportedOperationException("Implement in Wave 2A");
    }
}
