package com.trietng.scheduler.repository;

import com.trietng.scheduler.domain.QualificationCode;
import com.trietng.scheduler.domain.Technician;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface TechnicianRepository extends JpaRepository<Technician, Long> {

    List<Technician> findByDealershipIdOrderByIdAsc(Long dealershipId);

    @Query("""
            select t from Technician t
            where t.dealership.id = :dealershipId
              and t.active = true
              and :qualification member of t.qualifications
            order by t.id asc
            """)
    List<Technician> findActiveQualified(
            @Param("dealershipId") Long dealershipId,
            @Param("qualification") QualificationCode qualification);

    /**
     * Avoids SELECT DISTINCT ... FOR UPDATE, which PostgreSQL rejects.
     * Hibernate translates {@code member of} into an EXISTS subquery.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select t from Technician t
            where t.dealership.id = :dealershipId
              and t.active = true
              and :qualification member of t.qualifications
            order by t.id asc
            """)
    List<Technician> findActiveQualifiedForUpdate(
            @Param("dealershipId") Long dealershipId,
            @Param("qualification") QualificationCode qualification);
}
