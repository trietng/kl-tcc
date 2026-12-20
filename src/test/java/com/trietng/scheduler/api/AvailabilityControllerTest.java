package com.trietng.scheduler.api;

import com.trietng.scheduler.api.dto.AvailabilityResponse;
import com.trietng.scheduler.domain.exception.ResourceNotFoundException;
import com.trietng.scheduler.service.AvailabilityService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(AvailabilityController.class)
class AvailabilityControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AvailabilityService availabilityService;

    @Test
    void returnsAvailabilitySlotsForDate() throws Exception {
        LocalDate date = LocalDate.of(2027, 1, 15);
        Instant start = Instant.parse("2027-01-15T14:00:00Z");
        Instant end = Instant.parse("2027-01-15T15:00:00Z");
        AvailabilityResponse response = new AvailabilityResponse(
                1L,
                "NYC-01",
                "America/New_York",
                2L,
                "OIL_CHANGE",
                60,
                date,
                List.of(new AvailabilityResponse.SlotAvailability(start, end, 2, 3, true)));
        when(availabilityService.findAvailability(1L, 2L, date, null)).thenReturn(response);

        mockMvc.perform(get("/api/v1/dealerships/1/availability")
                        .param("serviceTypeId", "2")
                        .param("date", "2027-01-15"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dealershipId").value(1))
                .andExpect(jsonPath("$.serviceTypeCode").value("OIL_CHANGE"))
                .andExpect(jsonPath("$.durationMinutes").value(60))
                .andExpect(jsonPath("$.slots[0].startTime").value("2027-01-15T14:00:00Z"))
                .andExpect(jsonPath("$.slots[0].endTime").value("2027-01-15T15:00:00Z"))
                .andExpect(jsonPath("$.slots[0].availableBayCount").value(2))
                .andExpect(jsonPath("$.slots[0].availableTechnicianCount").value(3))
                .andExpect(jsonPath("$.slots[0].bookable").value(true));

        verify(availabilityService).findAvailability(1L, 2L, date, null);
    }

    @Test
    void forwardsOptionalStartTimeParameter() throws Exception {
        LocalDate date = LocalDate.of(2027, 1, 15);
        Instant requestedStart = Instant.parse("2027-01-15T15:00:00Z");
        AvailabilityResponse response = new AvailabilityResponse(
                1L, "NYC-01", "America/New_York", 2L, "OIL_CHANGE", 60, date, List.of());
        when(availabilityService.findAvailability(1L, 2L, date, requestedStart)).thenReturn(response);

        mockMvc.perform(get("/api/v1/dealerships/1/availability")
                        .param("serviceTypeId", "2")
                        .param("date", "2027-01-15")
                        .param("startTime", "2027-01-15T15:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.slots").isEmpty());

        verify(availabilityService).findAvailability(1L, 2L, date, requestedStart);
    }

    @Test
    void returnsProblemDetailWhenDealershipNotFound() throws Exception {
        LocalDate date = LocalDate.of(2027, 1, 15);
        when(availabilityService.findAvailability(999L, 2L, date, null))
                .thenThrow(new ResourceNotFoundException("DEALERSHIP_NOT_FOUND", "Dealership not found"));

        mockMvc.perform(get("/api/v1/dealerships/999/availability")
                        .param("serviceTypeId", "2")
                        .param("date", "2027-01-15"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("DEALERSHIP_NOT_FOUND"));
    }
}
