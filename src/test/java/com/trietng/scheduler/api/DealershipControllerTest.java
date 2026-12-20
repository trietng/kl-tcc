package com.trietng.scheduler.api;

import com.trietng.scheduler.api.dto.DealershipResponse;
import com.trietng.scheduler.api.dto.ServiceTypeResponse;
import com.trietng.scheduler.domain.BayType;
import com.trietng.scheduler.domain.QualificationCode;
import com.trietng.scheduler.service.ReferenceDataService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalTime;
import java.util.List;
import java.util.Set;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(DealershipController.class)
class DealershipControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ReferenceDataService referenceDataService;

    @Test
    void listsDealerships() throws Exception {
        DealershipResponse dealership = new DealershipResponse(
                1L,
                "NYC-01",
                "Downtown Motors",
                "America/New_York",
                LocalTime.of(8, 0),
                LocalTime.of(18, 0),
                List.of(new DealershipResponse.ServiceBaySummary(10L, "BAY-1", BayType.STANDARD, true)),
                List.of(new DealershipResponse.TechnicianSummary(
                        20L, "EMP-1", "Alex Rivera", true, Set.of(QualificationCode.GENERAL_MECHANIC))));
        when(referenceDataService.listDealerships()).thenReturn(List.of(dealership));

        mockMvc.perform(get("/api/v1/dealerships"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(1))
                .andExpect(jsonPath("$[0].code").value("NYC-01"))
                .andExpect(jsonPath("$[0].timezone").value("America/New_York"))
                .andExpect(jsonPath("$[0].bays[0].bayNumber").value("BAY-1"))
                .andExpect(jsonPath("$[0].bays[0].bayType").value("STANDARD"))
                .andExpect(jsonPath("$[0].technicians[0].employeeCode").value("EMP-1"));
    }

    @Test
    void listsServiceTypes() throws Exception {
        ServiceTypeResponse serviceType = new ServiceTypeResponse(
                2L,
                "BRAKE_SERVICE",
                "Brake Pad Replacement",
                90,
                QualificationCode.BRAKE_SPECIALIST,
                BayType.HEAVY_DUTY);
        when(referenceDataService.listServiceTypes()).thenReturn(List.of(serviceType));

        mockMvc.perform(get("/api/v1/service-types"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(2))
                .andExpect(jsonPath("$[0].code").value("BRAKE_SERVICE"))
                .andExpect(jsonPath("$[0].durationMinutes").value(90))
                .andExpect(jsonPath("$[0].requiredQualification").value("BRAKE_SPECIALIST"))
                .andExpect(jsonPath("$[0].requiredBayType").value("HEAVY_DUTY"));
    }
}
