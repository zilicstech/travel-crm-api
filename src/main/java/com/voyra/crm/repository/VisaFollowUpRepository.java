package com.voyra.crm.repository;

import com.voyra.crm.entity.VisaFollowUp;
import com.voyra.crm.enums.FollowUpStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface VisaFollowUpRepository extends JpaRepository<VisaFollowUp, String> {

    List<VisaFollowUp> findByStatusOrderByCreatedAtAsc(FollowUpStatus status);

    boolean existsByVisaIdAndStatus(String visaId, FollowUpStatus status);

    Optional<VisaFollowUp> findByIdAndVisaId(String id, String visaId);
}
