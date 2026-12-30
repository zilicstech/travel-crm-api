package com.voyra.crm.dto;

import com.voyra.crm.enums.InvoiceLifecycle;

import java.math.BigDecimal;
import java.time.LocalDate;

/** An issued invoice covering a booking, for the booking page's Invoices card (client request 2026-12-30). */
public record BookingInvoiceRow(String id, String invoiceNumber, LocalDate invoiceDate, BigDecimal grandTotal,
                                String currencyCode, InvoiceLifecycle status) {
}
