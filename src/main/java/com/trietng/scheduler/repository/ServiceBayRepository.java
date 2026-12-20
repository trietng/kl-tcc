package com.trietng.scheduler.repository;

import com.trietng.scheduler.domain.BayType;
import com.trietng.scheduler.domain.ServiceBay;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface ServiceBayRepository extends JpaRepository<ServiceBay, Long> {

    List<ServiceBay> findByDealershipIdOrderByIdAsc(Long dealershipId);

    List<ServiceBay> findByDealershipIdAndActiveTrueAndBayTypeInOrderByIdAsc(
            Long dealershipId, Collection<BayType> bayTypes);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select b from ServiceBay b
            where b.dealership.id = :dealershipId
              and b.active = true
              and b.bayType in :bayTypes
            order by b.id asc
            """)
    List<ServiceBay> findActiveCompatibleForUpdate(
            @Param("dealershipId") Long dealershipId,
            @Param("bayTypes") Collection<BayType> bayTypes);
}
