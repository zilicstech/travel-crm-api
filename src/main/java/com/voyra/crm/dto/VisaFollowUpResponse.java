package com.voyra.crm.dto;

import com.voyra.crm.enums.FollowUpStatus;
import com.voyra.crm.enums.VisaFollowUpOutcome;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "A visa follow-up with the case it is about")
public class VisaFollowUpResponse {

    @Schema(description = "id")
    private String id;
    @Schema(description = "visaId")
    private String visaId;
    @Schema(description = "caseNo")
    private Long caseNo;
    @Schema(description = "memberName")
    private String memberName;
    @Schema(description = "clientName")
    private String clientName;
    @Schema(description = "passportNumber")
    private String passportNumber;
    @Schema(description = "country")
    private String country;
    @Schema(description = "visaType")
    private String visaType;
    @Schema(description = "expiryDate")
    private LocalDate expiryDate;
    @Schema(description = "outcome")
    private VisaFollowUpOutcome outcome;
    @Schema(description = "note")
    private String note;
    @Schema(description = "dueDate")
    private LocalDate dueDate;
    @Schema(description = "status")
    private FollowUpStatus status;
    @Schema(description = "Who told the client (and when, createdAt)")
    private String createdByName;
    @Schema(description = "createdAt")
    private LocalDateTime createdAt;
    @Schema(description = "doneByName")
    private String doneByName;
    @Schema(description = "doneAt")
    private LocalDateTime doneAt;
}
