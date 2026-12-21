package com.voyra.crm.repository;

import com.voyra.crm.entity.AgencySetting;
import com.voyra.crm.enums.AgencySettingKind;
import com.voyra.crm.enums.ServiceType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface AgencySettingRepository extends JpaRepository<AgencySetting, String> {

    List<AgencySetting> findByKindOrderBySortOrderAsc(AgencySettingKind kind);

    List<AgencySetting> findByKindAndServiceTypeOrderBySortOrderAsc(AgencySettingKind kind, ServiceType serviceType);

    boolean existsByKind(AgencySettingKind kind);

    /** One add at a time per tenant and list until the transaction ends, so two people adding the same name make one row. */
    @Query(value = "select 1 from (select pg_advisory_xact_lock(hashtext(current_schema() || :kind))) l", nativeQuery = true)
    int lockKind(@Param("kind") String kind);

    java.util.Optional<AgencySetting> findFirstByKindAndNameIgnoreCase(AgencySettingKind kind, String name);

    boolean existsByKindAndNameIgnoreCase(AgencySettingKind kind, String name);

    boolean existsByKindAndServiceTypeAndNameIgnoreCase(AgencySettingKind kind, ServiceType serviceType, String name);
}
