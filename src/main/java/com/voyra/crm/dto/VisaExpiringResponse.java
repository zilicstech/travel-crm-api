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
@Schema(description = "A visa expiring within 15 days (or expired in the last 30 days) whose client has not been told yet")
public class VisaExpiringResponse {

    @Schema(description = "visaId")
    private String visaId;
    @Schema(description = "caseNo")
    private Long caseNo;
    @Schema(description = "The traveller", example = "Rohit Sharma")
    private String memberName;
    @Schema(description = "The client (account)", example = "Acme Travels")
    private String clientName;
    @Schema(description = "passportNumber")
    private String passportNumber;
    @Schema(description = "country")
    private String country;
    @Schema(description = "visaType")
    private String visaType;
    @Schema(description = "expiryDate")
    private LocalDate expiryDate;
    @Schema(description = "Days until it expires; negative once expired", example = "12")
    private long daysLeft;
}
