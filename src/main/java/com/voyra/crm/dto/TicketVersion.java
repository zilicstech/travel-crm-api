package com.voyra.crm.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** An e-ticket as it was before a reissue, kept on the voucher so the card shows the old version above the new. */
@Schema(description = "The ticket as it was before a reissue")
public record TicketVersion(
        LocalDateTime reissuedAt, String byId, String byName, String reason,
        List<VoucherLeg> legs, List<VoucherTraveller> travellers, String referenceNumber, String vendorId,
        @Schema(description = "As entered, in purchaseCurrency") BigDecimal purchasePrice,
        String purchaseCurrency,
        @Schema(description = "Base cost") BigDecimal netCost,
        BigDecimal sellingPrice) {
}
