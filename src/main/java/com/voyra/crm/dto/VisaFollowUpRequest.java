package com.voyra.crm.dto;

import com.voyra.crm.enums.VisaFollowUpOutcome;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "The client was told their visa is expiring: what they asked for becomes a follow-up")
public class VisaFollowUpRequest {

    @NotNull(message = "Pick what the client wants")
    @Schema(example = "EXTENSION")
    private VisaFollowUpOutcome outcome;

    @Size(max = 500, message = "Write at most 500 characters")
    @Schema(example = "Wants a 30-day extension; documents by Friday")
    private String note;

    @Schema(description = "When to come back to it; optional, not in the past", example = "2026-12-20")
    private LocalDate dueDate;
}
