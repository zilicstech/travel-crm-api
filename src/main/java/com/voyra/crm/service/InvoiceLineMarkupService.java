package com.voyra.crm.service;

import com.voyra.crm.dto.InvoiceResponse;
import com.voyra.crm.entity.Invoice;
import com.voyra.crm.entity.InvoiceLineItem;
import com.voyra.crm.repository.InvoiceLineItemRepository;
import com.voyra.crm.repository.InvoiceRepository;
import com.voyra.crm.util.InvoiceLifecyclePolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

/**
 * The markup changed on a draft invoice line (client request 2026-12-30): its voucher is re-priced at that flat markup
 * (selling side only) and the draft is worked out again, so its lines and GST follow.
 */
@Service
@RequiredArgsConstructor
public class InvoiceLineMarkupService {

    private final InvoiceRepository invoiceRepository;
    private final InvoiceLineItemRepository invoiceLineItemRepository;
    private final BookingDocumentService bookingDocumentService;
    private final InvoiceDocumentService invoiceDocumentService;

    @Transactional
    public InvoiceResponse setLineMarkup(String invoiceId, String lineId, BigDecimal markup) {
        Invoice invoice = invoiceRepository.findById(invoiceId)
                .orElseThrow(() -> new IllegalArgumentException("Invoice not found: " + invoiceId));
        InvoiceLifecyclePolicy.assertEditable(invoice.getStatus());
        InvoiceLineItem line = invoiceLineItemRepository.findById(lineId).filter(l -> invoiceId.equals(l.getInvoiceId()))
                .orElseThrow(() -> new IllegalArgumentException("Invoice line not found: " + lineId));
        if (line.getBookingDocumentId() == null) {
            throw new IllegalArgumentException("This line has no voucher - only a voucher's markup can change here");
        }
        bookingDocumentService.setMarkup(line.getBookingId() != null ? line.getBookingId() : invoice.getBookingId(),
                line.getBookingDocumentId(), markup);
        return invoiceDocumentService.rebuildDraft(invoiceId);
    }
}
