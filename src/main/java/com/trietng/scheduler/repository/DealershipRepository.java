package com.trietng.scheduler.repository;

import com.trietng.scheduler.domain.Dealership;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface DealershipRepository extends JpaRepository<Dealership, Long> {

    List<Dealership> findAllByOrderByIdAsc();
}
