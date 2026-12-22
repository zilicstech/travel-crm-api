package com.voyra.crm.util;

import com.voyra.crm.dto.BookingDocumentResponse;
import com.voyra.crm.dto.BookingResponse;
import com.voyra.crm.dto.CancellationDetailResponse;
import com.voyra.crm.dto.CancellationRowResponse;
import com.voyra.crm.enums.BookingStatus;

import java.util.List;
import java.util.Set;

/**
 * What an agent sees of a booking they may read but not change (owner ruling 2026-12-21): everything but its cost, profit,
 * markup, supplier money, payment details and uploaded files. The selling price and what the client owes or paid stay, except on a
 * cancelled booking: there every amount billed, received or refunded works out to the charges kept, sometimes the cost itself.
 * A new money field on these responses is cleared here too; {@code BookingViewOnlyTest} fails on one that is not.
 */
public final class BookingViewOnly {

    /** Activity whose text carries amounts. */
    private static final Set<String> MONEY_ACTIVITY = Set.of("TICKET_REISSUED", "PASSENGERS_CANCELLED");

    private BookingViewOnly() {
    }

    public static BookingResponse redact(BookingResponse r) {
        r.setViewOnly(true);
        r.setNetCost(null);
        r.setProfit(null);
        r.setMarginPercent(null);
        r.setLowMargin(null);
        r.setMarkupMode(null);
        r.setMarkupValue(null);
        r.setPurchaseCurrency(null);
        r.setCancellationSupplierCharge(null);
        r.setCancellationAirlineCharge(null);
        r.setCancellationAgencyFee(null);
        r.setChargesToCollectInr(null);
        r.setSupplierRefundExpected(null);
        r.setSupplierRefundReceived(null);
        r.setSupplierRefundClaimAmount(null);
        r.setSupplierRefundClaimBy(null);
        if (r.getBookingStatus() == BookingStatus.CANCELLED) {
            r.setInvoicedTotalInr(null);
            r.setReceivedTotalInr(null);
            r.setRefundedTotalInr(null);
            r.setRefundAmount(null);
            r.setCustomerRefundDue(null);
        }
        r.getDocuments().forEach(BookingViewOnly::redact);
        return r;
    }

    private static void redact(BookingDocumentResponse d) {
        // the uploaded file may be the supplier's own invoice
        d.setHasFile(false);
        d.setFileName(null);
        d.setNetCost(null);
        d.setMarkupMode(null);
        d.setMarkupValue(null);
        d.setMarkupCurrency(null);
        d.setMarkupInput(null);
        d.setMarkupRate(null);
        d.setPurchaseCurrency(null);
        d.setPurchasePrice(null);
        if (d.getReissueHistory() != null) d.setReissueHistory(d.getReissueHistory().stream().map(com.voyra.crm.dto.TicketVersion::withoutCost).toList());
        d.setPurchaseRate(null);
        d.setPaymentMode(null);
        d.setPaymentRef(null);
        d.setPaymentBank(null);
        d.setSupplierInvoiceId(null);
        d.setCharges(null);
        d.setCommissionMode(null);
        d.setCommissionValue(null);
        d.setCommission(null);
        d.setCommissionInr(null);
        d.setSupplierTdsRate(null);
        d.setSupplierTds(null);
    }

    public static CancellationRowResponse redact(CancellationRowResponse r) {
        r.setViewOnly(true);
        r.setCancellationCharges(null);
        r.setCustomerRefundDue(null);
        r.setRefundedToClient(null);
        r.setSupplierRefundExpected(null);
        r.setSupplierRefundReceived(null);
        return r;
    }

    public static CancellationDetailResponse redact(CancellationDetailResponse d) {
        redact(d.getRow());
        d.setVoyraRequests(List.of());
        d.setActivity(d.getActivity().stream().filter(a -> !MONEY_ACTIVITY.contains(a.getKind())).toList());
        return d;
    }
}
