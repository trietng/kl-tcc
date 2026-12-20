package com.trietng.scheduler.api.dto;

import com.trietng.scheduler.domain.BayType;
import com.trietng.scheduler.domain.QualificationCode;

import java.time.LocalTime;
import java.util.List;
import java.util.Set;

public record DealershipResponse(
        Long id,
        String code,
        String name,
        String timezone,
        LocalTime openTime,
        LocalTime closeTime,
        List<ServiceBaySummary> bays,
        List<TechnicianSummary> technicians) {

    public record ServiceBaySummary(
            Long id,
            String bayNumber,
            BayType bayType,
            boolean active) {
    }

    public record TechnicianSummary(
            Long id,
            String employeeCode,
            String fullName,
            boolean active,
            Set<QualificationCode> qualifications) {
    }
}
