package com.trietng.scheduler.api.dto;

import com.trietng.scheduler.domain.BayType;
import com.trietng.scheduler.domain.QualificationCode;

public record ServiceTypeResponse(
        Long id,
        String code,
        String name,
        int durationMinutes,
        QualificationCode requiredQualification,
        BayType requiredBayType) {
}
