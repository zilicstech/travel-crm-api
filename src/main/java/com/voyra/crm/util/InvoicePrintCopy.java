package com.voyra.crm.util;

import com.voyra.crm.entity.Invoice;
import com.voyra.crm.entity.InvoiceLineItem;
import com.voyra.crm.entity.InvoiceTax;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * An issued invoice re-expressed in another currency for the client to read (client request 2026-12-30): detached
 * copies of the invoice, its lines and taxes with every amount in the invoice's own currency moved to the target at
 * {@code invoice rate / target rate}. The base ({@code *Inr}) figures stay, so the renderers print the base beside the
 * target as they do for any foreign invoice. Never saved.
 */
public record InvoicePrintCopy(Invoice invoice, List<InvoiceLineItem> lines, List<InvoiceTax> taxes) {

    /** @param rate 1 unit of {@code code} in base; ignored (1) when {@code code} is the base currency */
    public static InvoicePrintCopy of(Invoice invoice, List<InvoiceLineItem> lines, List<InvoiceTax> taxes,
                                      String code, BigDecimal rate, String base) {
        BigDecimal target = code.equals(base) ? BigDecimal.ONE : rate;
        BigDecimal k = invoice.getFxRateToInr().divide(target, 12, RoundingMode.HALF_UP);
        Invoice copy = invoice.toBuilder()
                .currencyCode(code).fxRateToInr(target)
                .printNote("Reference copy: amounts in " + code + (code.equals(base) ? "" : " at 1 " + code + " = "
                        + base + " " + target.stripTrailingZeros().toPlainString()) + ". Tax invoice issued in "
                        + invoice.getCurrencyCode() + ".")
                .passThroughAmount(m(invoice.getPassThroughAmount(), k)).subtotal(m(invoice.getSubtotal(), k))
                .discountTotal(m(invoice.getDiscountTotal(), k)).taxableValue(m(invoice.getTaxableValue(), k))
                .cgstAmount(m(invoice.getCgstAmount(), k)).sgstAmount(m(invoice.getSgstAmount(), k))
                .igstAmount(m(invoice.getIgstAmount(), k)).gstTotal(m(invoice.getGstTotal(), k))
                .tcsBaseAmount(m(invoice.getTcsBaseAmount(), k)).tcsAmount(m(invoice.getTcsAmount(), k))
                .otherTaxTotal(m(invoice.getOtherTaxTotal(), k)).roundOff(m(invoice.getRoundOff(), k))
                .grandTotal(m(invoice.getGrandTotal(), k)).amountReceived(m(invoice.getAmountReceived(), k))
                .creditNoteTotal(m(invoice.getCreditNoteTotal(), k)).balanceDue(m(invoice.getBalanceDue(), k))
                .build();
        List<InvoiceLineItem> copiedLines = lines.stream().map(l -> l.toBuilder()
                .unitPrice(m(l.getUnitPrice(), k)).lineSubtotal(m(l.getLineSubtotal(), k))
                .discountAmount(m(l.getDiscountAmount(), k)).taxableValue(m(l.getTaxableValue(), k))
                .cgstAmount(m(l.getCgstAmount(), k)).sgstAmount(m(l.getSgstAmount(), k)).igstAmount(m(l.getIgstAmount(), k))
                .lineTotal(m(l.getLineTotal(), k)).fareAmount(m(l.getFareAmount(), k)).taxAmount(m(l.getTaxAmount(), k))
                .charges(charges(l.getCharges(), k)).build()).toList();
        List<InvoiceTax> copiedTaxes = taxes.stream().map(t -> t.toBuilder()
                .flatAmount(m(t.getFlatAmount(), k)).cgstAmount(m(t.getCgstAmount(), k)).sgstAmount(m(t.getSgstAmount(), k))
                .igstAmount(m(t.getIgstAmount(), k)).amount(m(t.getAmount(), k))
                .printBaseCgst(m(t.getCgstAmount(), invoice.getFxRateToInr())).printBaseSgst(m(t.getSgstAmount(), invoice.getFxRateToInr()))
                .printBaseIgst(m(t.getIgstAmount(), invoice.getFxRateToInr())).build()).toList();
        return new InvoicePrintCopy(copy, copiedLines, copiedTaxes);
    }

    private static Map<String, BigDecimal> charges(Map<String, BigDecimal> charges, BigDecimal k) {
        if (charges == null) return null;
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        charges.forEach((key, v) -> out.put(key, m(v, k)));
        return out;
    }

    private static BigDecimal m(BigDecimal amount, BigDecimal k) {
        return amount == null ? null : amount.multiply(k).setScale(2, RoundingMode.HALF_UP);
    }
}
