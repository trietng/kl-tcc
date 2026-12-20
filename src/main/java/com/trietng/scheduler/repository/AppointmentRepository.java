package com.trietng.scheduler.repository;

import com.trietng.scheduler.domain.Appointment;
import com.trietng.scheduler.domain.AppointmentStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface AppointmentRepository extends JpaRepository<Appointment, Long>, JpaSpecificationExecutor<Appointment> {

    Optional<Appointment> findByIdempotencyKey(String idempotencyKey);

    @Query("""
            select case when count(a) > 0 then true else false end
            from Appointment a
            where a.vehicle.id = :vehicleId
              and a.status = :status
              and a.startTime < :endTime
              and a.endTime > :startTime
            """)
    boolean existsOverlappingForVehicle(
            @Param("vehicleId") Long vehicleId,
            @Param("status") AppointmentStatus status,
            @Param("startTime") Instant startTime,
            @Param("endTime") Instant endTime);

    @Query("""
            select a from Appointment a
            where a.dealership.id = :dealershipId
              and a.status = :status
              and a.startTime < :endTime
              and a.endTime > :startTime
            """)
    List<Appointment> findOverlappingByDealership(
            @Param("dealershipId") Long dealershipId,
            @Param("status") AppointmentStatus status,
            @Param("startTime") Instant startTime,
            @Param("endTime") Instant endTime);
}
