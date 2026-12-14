package com.voyra.crm.repository;

import com.voyra.crm.entity.VisaType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface VisaTypeRepository extends JpaRepository<VisaType, String> {

    List<VisaType> findByActiveTrueOrderBySortOrderAscNameAsc();

    List<VisaType> findAllByOrderBySortOrderAscNameAsc();
}
