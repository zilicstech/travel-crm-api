package com.voyra.crm.repository;

import com.voyra.crm.entity.JournalEntry;
import com.voyra.crm.enums.JournalPurpose;
import com.voyra.crm.enums.JournalSourceType;
import com.voyra.crm.enums.JournalStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface JournalEntryRepository extends JpaRepository<JournalEntry, String> {

    Optional<JournalEntry> findBySourceTypeAndSourceIdAndPurpose(
            JournalSourceType sourceType, String sourceId, JournalPurpose purpose);

    boolean existsBySourceTypeAndSourceIdAndPurpose(
            JournalSourceType sourceType, String sourceId, JournalPurpose purpose);

    List<JournalEntry> findByEntryDateBetween(LocalDate from, LocalDate to);

    /** The journal register's source query - newest first. */
    List<JournalEntry> findByEntryDateBetweenOrderByEntryDateDescEntryNumberDesc(LocalDate from, LocalDate to);

    List<JournalEntry> findByIdIn(Collection<String> ids);

    /** Every entry one document posted (an invoice: raised, recognised, reversed), oldest first. */
    List<JournalEntry> findBySourceIdOrderByEntryDateAscEntryNumberAsc(String sourceId);

    List<JournalEntry> findByStatus(JournalStatus status);

    /** Row lock for editing or reversing a manual journal, so the two cannot interleave. */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select e from JournalEntry e where e.id = :id")
    Optional<JournalEntry> findByIdForUpdate(@org.springframework.data.repository.query.Param("id") String id);
}
