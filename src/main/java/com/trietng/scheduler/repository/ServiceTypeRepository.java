package com.trietng.scheduler.repository;

import com.trietng.scheduler.domain.ServiceType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ServiceTypeRepository extends JpaRepository<ServiceType, Long> {

    List<ServiceType> findAllByOrderByIdAsc();
}
