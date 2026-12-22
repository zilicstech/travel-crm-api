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
        @Schema(description = "As entered, in purchaseCurrency; hidden from a view-only agent") BigDecimal purchasePrice,
        @Schema(description = "Hidden from a view-only agent") String purchaseCurrency,
        @Schema(description = "Base cost; hidden from a view-only agent") BigDecimal netCost,
        BigDecimal sellingPrice) {

    /** What a view-only agent may see: everything but the cost side. */
    public TicketVersion withoutCost() {
        return new TicketVersion(reissuedAt, byId, byName, reason, legs, travellers, referenceNumber, vendorId, null, null, null, sellingPrice);
    }
}
