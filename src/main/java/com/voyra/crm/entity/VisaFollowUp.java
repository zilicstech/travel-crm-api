package com.voyra.crm.entity;

import com.voyra.crm.enums.FollowUpStatus;
import com.voyra.crm.enums.VisaFollowUpOutcome;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** What a client asked for once told their visa is expiring; open until accomplished, never deleted. */
@Entity
@Table(name = "visa_follow_up")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder(toBuilder = true)
public class VisaFollowUp {

    @Id
    @Column(name = "id", length = 36)
    private String id;

    @Column(name = "visa_id", nullable = false, length = 36)
    private String visaId;

    /** The expiry date the client was told about; a visa extended to a new one is reminded again. */
    @Column(name = "visa_expiry", nullable = false)
    private LocalDate visaExpiry;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", nullable = false, length = 20)
    private VisaFollowUpOutcome outcome;

    @Column(name = "note", length = 500)
    private String note;

    @Column(name = "due_date")
    private LocalDate dueDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private FollowUpStatus status;

    @Column(name = "created_by", nullable = false, length = 36)
    private String createdBy;

    @Column(name = "created_by_name", nullable = false, length = 150)
    private String createdByName;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "done_by", length = 36)
    private String doneBy;

    @Column(name = "done_by_name", length = 150)
    private String doneByName;

    @Column(name = "done_at")
    private LocalDateTime doneAt;
}
