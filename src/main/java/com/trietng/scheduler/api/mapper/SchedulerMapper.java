package com.trietng.scheduler.api.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.MappingConstants;
import org.mapstruct.ReportingPolicy;

/**
 * Compile-time MapStruct mapper isolating the HTTP DTO contract from JPA entities.
 * Mapping methods are added and tested via TDD in Wave 1B.
 */
@Mapper(
        componentModel = MappingConstants.ComponentModel.SPRING,
        unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface SchedulerMapper {
}
