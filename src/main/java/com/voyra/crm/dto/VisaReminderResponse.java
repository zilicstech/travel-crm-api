package com.voyra.crm.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "A visa case whose reminded date (a Date field with Remind a day before) is today or tomorrow")
public class VisaReminderResponse {

    @Schema(example = "v1")
    private String visaId;

    @Schema(example = "1042")
    private Long caseNo;

    @Schema(description = "The traveller", example = "Rohit Sharma")
    private String memberName;

    @Schema(description = "The client (account)", example = "Walk-in Client")
    private String clientName;

    @Schema(example = "W9670231")
    private String passportNumber;

    @Schema(example = "United Arab Emirates")
    private String country;

    @Schema(example = "A2A")
    private String visaType;

    @Schema(description = "The Date field's label", example = "Fingerprint Appointment")
    private String fieldLabel;

    @Schema(example = "2026-12-13")
    private LocalDate date;
}
