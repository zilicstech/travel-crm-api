package com.voyra.crm.service;

import com.voyra.crm.dto.InvoiceResponse;
import com.voyra.crm.entity.Invoice;
import com.voyra.crm.entity.InvoiceLineItem;
import com.voyra.crm.enums.InvoiceLifecycle;
import com.voyra.crm.repository.InvoiceLineItemRepository;
import com.voyra.crm.repository.InvoiceRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InvoiceLineMarkupServiceTest {

    @Mock InvoiceRepository invoiceRepository;
    @Mock InvoiceLineItemRepository invoiceLineItemRepository;
    @Mock BookingDocumentService bookingDocumentService;
    @Mock InvoiceDocumentService invoiceDocumentService;
    @InjectMocks InvoiceLineMarkupService service;

    private static final BigDecimal MARKUP = new BigDecimal("500");

    private void draft(InvoiceLifecycle status) {
        when(invoiceRepository.findById("I1")).thenReturn(Optional.of(Invoice.builder().id("I1").bookingId("B0").status(status).build()));
    }

    @Test
    void aVoucherLinesMarkupReachesItsVoucherAndTheDraftIsWorkedOutAgain() {
        draft(InvoiceLifecycle.DRAFT);
        when(invoiceLineItemRepository.findById("L1")).thenReturn(Optional.of(InvoiceLineItem.builder().id("L1").invoiceId("I1")
                .bookingId("B1").bookingDocumentId("D1").build()));
        when(invoiceLineItemRepository.findById("L2")).thenReturn(Optional.of(InvoiceLineItem.builder().id("L2").invoiceId("I1")
                .bookingDocumentId("D2").build()));
        InvoiceResponse rebuilt = InvoiceResponse.builder().id("I1").build();
        when(invoiceDocumentService.rebuildDraft("I1")).thenReturn(rebuilt);

        assertThat(service.setLineMarkup("I1", "L1", MARKUP)).isSameAs(rebuilt);
        verify(bookingDocumentService).setMarkup("B1", "D1", MARKUP);
        // an older line without its own booking is the invoice's booking's
        service.setLineMarkup("I1", "L2", MARKUP);
        verify(bookingDocumentService).setMarkup("B0", "D2", MARKUP);
    }

    @Test
    void onlyAVoucherLineOfADraftTakesAMarkup() {
        assertThatThrownBy(() -> service.setLineMarkup("I9", "L1", MARKUP)).hasMessage("Invoice not found: I9");
        draft(InvoiceLifecycle.ISSUED);
        assertThatThrownBy(() -> service.setLineMarkup("I1", "L1", MARKUP)).isInstanceOf(IllegalStateException.class);

        draft(InvoiceLifecycle.DRAFT);
        when(invoiceLineItemRepository.findById("L9")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.setLineMarkup("I1", "L9", MARKUP)).hasMessage("Invoice line not found: L9");
        when(invoiceLineItemRepository.findById("LX")).thenReturn(Optional.of(InvoiceLineItem.builder().id("LX").invoiceId("I2").bookingDocumentId("D1").build()));
        assertThatThrownBy(() -> service.setLineMarkup("I1", "LX", MARKUP)).hasMessage("Invoice line not found: LX");
        when(invoiceLineItemRepository.findById("L3")).thenReturn(Optional.of(InvoiceLineItem.builder().id("L3").invoiceId("I1").build()));
        assertThatThrownBy(() -> service.setLineMarkup("I1", "L3", MARKUP))
                .hasMessage("This line has no voucher - only a voucher's markup can change here");
        verifyNoInteractions(bookingDocumentService);
        verify(invoiceDocumentService, never()).rebuildDraft(any());
    }
}
