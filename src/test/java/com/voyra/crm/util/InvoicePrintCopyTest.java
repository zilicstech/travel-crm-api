package com.voyra.crm.util;

import com.voyra.crm.entity.Invoice;
import com.voyra.crm.entity.InvoiceLineItem;
import com.voyra.crm.entity.InvoiceTax;
import com.voyra.crm.entity.Tenant;
import com.voyra.crm.enums.InvoiceLifecycle;
import com.voyra.crm.enums.InvoiceServiceCategory;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** An issued invoice printed in another currency for the client (client request 2026-12-30). */
class InvoicePrintCopyTest {

    private static Invoice invoice() {
        return Invoice.builder().id("I1").invoiceNumber("ITI00000001").status(InvoiceLifecycle.ISSUED)
                .serviceCategory(InvoiceServiceCategory.AIR_INTERNATIONAL).clientName("Asha").currencyCode("INR")
                .taxableValue(new BigDecimal("140996.00")).roundOff(BigDecimal.ZERO).gstTotal(new BigDecimal("360.00"))
                .grandTotal(new BigDecimal("141356.00")).grandTotalInr(new BigDecimal("141356.00"))
                .balanceDue(new BigDecimal("141356.00")).invoiceDate(LocalDate.of(2026, 9, 19)).build();
    }

    private static InvoiceLineItem ticket() {
        return InvoiceLineItem.builder().id("L1").bookingDocumentId("V1").description("DLA to BOM")
                .unitPrice(new BigDecimal("140996.00")).lineSubtotal(new BigDecimal("140996.00"))
                .taxableValue(new BigDecimal("140996.00")).lineTotal(new BigDecimal("140996.00"))
                .charges(Map.of("basic", new BigDecimal("130000.00"), "yq", new BigDecimal("8996.00"))).build();
    }

    private static List<InvoiceTax> gst() {
        return List.of(InvoiceTax.builder().label("GST 18%").ratePercent(new BigDecimal("18"))
                .cgstAmount(new BigDecimal("180.00")).sgstAmount(new BigDecimal("180.00")).igstAmount(BigDecimal.ZERO)
                .amount(new BigDecimal("360.00")).visibleToCustomer(true).build());
    }

    private static Tenant agency() {
        Tenant t = new Tenant();
        t.setAgencyName("Test Agency");
        t.setBaseCurrencyCode("INR");
        return t;
    }

    @Test
    void aRupeeInvoiceInDollarsConvertsEveryAmountKeepsTheBaseAndSaysItIsACopy() {
        Invoice original = invoice();
        InvoicePrintCopy copy = InvoicePrintCopy.of(original, List.of(ticket()), gst(), "USD", new BigDecimal("85"), "INR");

        assertThat(copy.invoice().getCurrencyCode()).isEqualTo("USD");
        assertThat(copy.invoice().getFxRateToInr()).isEqualByComparingTo("85");
        assertThat(copy.invoice().getGrandTotal()).isEqualByComparingTo("1663.01");
        assertThat(copy.invoice().getTaxableValue()).isEqualByComparingTo("1658.78");
        assertThat(copy.invoice().getBalanceDue()).isEqualByComparingTo("1663.01");
        assertThat(copy.invoice().getPassThroughAmount()).isNull();
        assertThat(copy.invoice().getGrandTotalInr()).isEqualByComparingTo("141356.00");
        assertThat(copy.invoice().getPrintNote()).isEqualTo("Reference copy: amounts in USD at 1 USD = INR 85. Tax invoice issued in INR.");
        assertThat(copy.lines().get(0).getTaxableValue()).isEqualByComparingTo("1658.78");
        assertThat(copy.lines().get(0).getCharges()).containsEntry("basic", new BigDecimal("1529.41")).containsEntry("yq", new BigDecimal("105.84"));
        assertThat(copy.lines().get(0).getFareAmount()).isNull();
        assertThat(copy.taxes().get(0).getAmount()).isEqualByComparingTo("4.24");
        assertThat(copy.taxes().get(0).getFlatAmount()).isNull();
        // the GST actually charged, in base, rides along for the "(INR ...)" beside each part
        assertThat(copy.taxes().get(0).getPrintBaseCgst()).isEqualByComparingTo("180.00");
        assertThat(copy.taxes().get(0).getPrintBaseIgst()).isEqualByComparingTo("0.00");
        // the issued invoice is untouched
        assertThat(original.getCurrencyCode()).isEqualTo("INR");
        assertThat(original.getGrandTotal()).isEqualByComparingTo("141356.00");
        assertThat(original.getPrintNote()).isNull();
    }

    @Test
    void aDollarInvoiceInRupeesUsesItsOwnRateAndIgnoresTheTypedOne() {
        Invoice usd = invoice().toBuilder().currencyCode("USD").fxRateToInr(new BigDecimal("85"))
                .grandTotal(new BigDecimal("100.00")).taxableValue(new BigDecimal("99.00")).build();
        InvoiceLineItem line = ticket().toBuilder().charges(null).taxableValue(new BigDecimal("99.00")).build();

        InvoicePrintCopy copy = InvoicePrintCopy.of(usd, List.of(line), List.of(), "INR", new BigDecimal("3"), "INR");

        assertThat(copy.invoice().getCurrencyCode()).isEqualTo("INR");
        assertThat(copy.invoice().getFxRateToInr()).isEqualByComparingTo("1");
        assertThat(copy.invoice().getGrandTotal()).isEqualByComparingTo("8500.00");
        assertThat(copy.lines().get(0).getTaxableValue()).isEqualByComparingTo("8415.00");
        assertThat(copy.lines().get(0).getCharges()).isNull();
        assertThat(copy.invoice().getPrintNote()).isEqualTo("Reference copy: amounts in INR. Tax invoice issued in USD.");
    }

    @Test
    void theTypedRateIsShownAsTyped() {
        InvoicePrintCopy copy = InvoicePrintCopy.of(invoice(), List.of(ticket()), gst(), "USD", new BigDecimal("85.123456"), "INR");
        assertThat(copy.invoice().getPrintNote()).isEqualTo("Reference copy: amounts in USD at 1 USD = INR 85.123456. Tax invoice issued in INR.");
    }

    @Test
    void bothLayoutsPrintTheNoteUnderTheTitle() {
        InvoicePrintCopy copy = InvoicePrintCopy.of(invoice(), List.of(ticket()), gst(), "USD", new BigDecimal("85"), "INR");

        String air = PdfText.flat(AirInvoicePdfRenderer.write(copy.invoice(), copy.lines(), copy.taxes(), agency(), Map.of(), null, null));
        assertThat(air).contains(PdfText.flat("Reference copy: amounts in USD at 1 USD = INR 85. Tax invoice issued in INR."),
                PdfText.flat("Total Amount in USD"), "1663.01");
        // CGST 2.12 USD is 180.00 charged, not 2.12 x 85 = 180.20
        assertThat(air).contains(PdfText.flat("(INR 180.00)")).doesNotContain("180.20");
        String general = PdfText.flat(InvoicePdfRenderer.write(copy.invoice(), copy.lines()));
        assertThat(general).contains(PdfText.flat("Reference copy: amounts in USD"));
    }
}
