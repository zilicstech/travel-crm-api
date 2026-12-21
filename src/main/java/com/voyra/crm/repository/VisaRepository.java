package com.voyra.crm.repository;

import com.voyra.crm.entity.Visa;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Repository
public interface VisaRepository extends JpaRepository<Visa, String>, org.springframework.data.jpa.repository.JpaSpecificationExecutor<Visa> {

    List<Visa> findByAgentId(String agentId);

    /** Row lock on a case, so two people informing its client at once record one follow-up. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT v FROM Visa v WHERE v.id = :id")
    Optional<Visa> findByIdForUpdate(@Param("id") String id);

    /**
     * Cases (an agent's own when {@code agentId} is set) whose visa expires between the two dates, not rejected, and whose
     * client has not been told of that expiry (no follow-up about it, and none open), soonest first.
     */
    @Query("SELECT v FROM Visa v WHERE v.expiryDate BETWEEN :from AND :until"
            + " AND v.status <> com.voyra.crm.enums.VisaStatus.REJECTED AND (:agentId IS NULL OR v.agentId = :agentId)"
            + " AND NOT EXISTS (SELECT 1 FROM VisaFollowUp f WHERE f.visaId = v.id"
            + " AND (f.visaExpiry = v.expiryDate OR f.status = com.voyra.crm.enums.FollowUpStatus.OPEN)) ORDER BY v.expiryDate, v.caseNo")
    List<Visa> findExpiringUntold(@Param("from") LocalDate from, @Param("until") LocalDate until, @Param("agentId") String agentId);

    Page<Visa> findByAgentId(String agentId, Pageable pageable);

    List<Visa> findByClientId(String clientId);

    /** Agency-wide calendar feed. */
    List<Visa> findByAppointmentDateBetween(LocalDate from, LocalDate to);

    List<Visa> findByAgentIdAndAppointmentDateBetween(String agentId, LocalDate from, LocalDate to);

    @Modifying
    @Query("UPDATE Visa v SET v.agentName = :name WHERE v.agentId = :agentId")
    void updateAgentNameForAgent(@Param("agentId") String agentId, @Param("name") String name);

    @Modifying
    @Query("UPDATE Visa v SET v.clientName = :name WHERE v.clientId = :clientId")
    void updateClientNameForClient(@Param("clientId") String clientId, @Param("name") String name);

    /** A renamed Dropdown option: every application holding the old option now holds the new one (field id and values bound, never spliced into SQL). */
    @Modifying
    @Query(value = "UPDATE visa SET field_values = jsonb_set(field_values, ARRAY[CAST(:fieldId AS text)], to_jsonb(CAST(:newValue AS text)))"
            + " WHERE field_values ->> CAST(:fieldId AS text) = :oldValue", nativeQuery = true)
    int renameOption(@Param("fieldId") String fieldId, @Param("oldValue") String oldValue, @Param("newValue") String newValue);

    @Modifying
    @Query("UPDATE Visa v SET v.memberName = :name WHERE v.memberId = :memberId")
    void updateMemberNameForMember(@Param("memberId") String memberId, @Param("name") String name);

    @Modifying
    @Query("UPDATE Visa v SET v.vendorName = :name WHERE v.vendorId = :vendorId")
    void updateVendorNameForVendor(@Param("vendorId") String vendorId, @Param("name") String name);
}
