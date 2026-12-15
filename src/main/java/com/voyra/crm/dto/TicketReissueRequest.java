package com.voyra.crm.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Reissues a flight e-ticket: new dates (and flights or times), and a new fare that replaces the old one")
public class TicketReissueRequest {

    @NotEmpty(message = "Give the ticket's flights with their new dates")
    @Valid
    @Schema(description = "Every flight of the ticket, in order, same route; travel date required")
    private List<VoucherLeg> legs;

    @Size(max = 100, message = "PNR must be 100 characters or fewer")
    @Schema(description = "New PNR; blank keeps the old one", example = "XYZ789")
    private String referenceNumber;

    @NotNull(message = "Enter the new purchase price")
    @DecimalMin(value = "0", inclusive = false, message = "Purchase price must be more than 0")
    @Schema(description = "The new purchase price, in the ticket's purchase currency", example = "12500")
    private BigDecimal purchasePrice;

    @NotNull(message = "Enter the new selling price")
    @DecimalMin(value = "0", inclusive = false, message = "Selling price must be more than 0")
    @Schema(description = "The new selling price, in the base currency", example = "14000")
    private BigDecimal sellingPrice;

    @Schema(description = "Supplier of the reissue; blank keeps the ticket's")
    private String vendorId;

    @Size(max = 300, message = "Reason must be 300 characters or fewer")
    @Schema(example = "Client moved the trip by a week")
    private String reason;
}
