package com.gestordevendas.api.order;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

import java.util.*;

public interface CustomerOrderRepository extends JpaRepository<CustomerOrder, UUID> {
    @EntityGraph(attributePaths = {"company", "client", "conversionUser"})
    Optional<CustomerOrder> findByIdAndCompanyId(UUID id, UUID companyId);

    @EntityGraph(attributePaths = {"company", "client", "conversionUser"})
    List<CustomerOrder> findAllByCompanyIdOrderByCreatedAtDesc(UUID companyId);

    @EntityGraph(attributePaths = {"company", "client"})
    Optional<CustomerOrder> findFirstByCompanyIdAndClientIdAndStatusInOrderByCreatedAtDesc(
            UUID companyId, UUID clientId, Collection<CustomerOrderStatus> statuses);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from CustomerOrder o where o.id = :id and o.company.id = :companyId")
    Optional<CustomerOrder> findForUpdate(@Param("id") UUID id, @Param("companyId") UUID companyId);
    boolean existsByCompanyIdAndClientIdAndStatus(UUID companyId, UUID clientId, CustomerOrderStatus status);
    java.util.Optional<CustomerOrder> findByIdAndCompanyIdAndClientId(UUID id, UUID companyId, UUID clientId);
}
