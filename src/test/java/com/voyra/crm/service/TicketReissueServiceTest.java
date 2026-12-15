package com.voyra.crm.service;

import com.voyra.crm.dto.BookingDocumentCreateRequest;
import com.voyra.crm.dto.BookingDocumentResponse;
import com.voyra.crm.dto.TicketReissueRequest;
import com.voyra.crm.dto.VoucherLeg;
import com.voyra.crm.dto.VoucherTraveller;
import com.voyra.crm.entity.Booking;
import com.voyra.crm.entity.BookingDocument;
import com.voyra.crm.enums.BookingDocumentType;
import com.voyra.crm.enums.BookingStatus;
import com.voyra.crm.enums.BookingType;
import com.voyra.crm.enums.MarkupMode;
import com.voyra.crm.exception.BookingConflictException;
import com.voyra.crm.repository.BookingDocumentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TicketReissueServiceTest {

    @Mock private BookingService bookingService;
    @Mock private BookingDocumentService documentService;
    @Mock private BookingDocumentRepository documentRepository;
    @Mock private BookingActivityService activityService;
    @Mock private com.voyra.crm.repository.BookingRepository bookingRepository;
    @InjectMocks private TicketReissueService service;

    private static final LocalDate JAN12 = LocalDate.of(2027, 1, 12);
    private static final LocalDate JAN20 = LocalDate.of(2027, 1, 20);

    private Booking booking;
    private BookingDocument ticket;

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static VoucherLeg leg(String from, String to, LocalDate date) {
        return VoucherLeg.builder().from(from).to(to).travelDate(date).build();
    }

    private static TicketReissueRequest.TicketReissueRequestBuilder request(VoucherLeg... legs) {
        return TicketReissueRequest.builder().legs(List.of(legs)).purchasePrice(d("12500")).sellingPrice(d("14000"));
    }

    @BeforeEach
    void setUp() {
        booking = Booking.builder().id("B1").type(BookingType.FLIGHT).bookingStatus(BookingStatus.CONFIRMED)
                .journeyDate(JAN12).departureDate(JAN12).returnDate(LocalDate.of(2027, 1, 18)).build();
        VoucherLeg back = leg("DXB", "DEL", LocalDate.of(2027, 1, 18));
        back.setReturnFlight(true);
        ticket = BookingDocument.builder().id("D1").bookingId("B1").docType(BookingDocumentType.E_TICKET).referenceNumber("ABC123")
                .netCost(d("10000")).sellingPrice(d("11000")).vendorId("V1").notes("Window")
                .travellers(new ArrayList<>(List.of(VoucherTraveller.builder().memberId("M1").name("Asha").cancelled(true).build())))
                .legs(List.of(leg("DEL", "DXB", JAN12), back)).build();
        given(bookingService.lockForVoucher("B1")).willReturn(booking);
        given(bookingRepository.findById("B1")).willReturn(Optional.of(booking));
        given(bookingService.invoiced("B1")).willReturn(new InvoiceLineSource.Invoiced(BigDecimal.ZERO, Set.of(), null));
        given(bookingService.draftVoucherIds("B1")).willReturn(Set.of());
        given(documentRepository.findByIdAndBookingId("D1", "B1")).willReturn(Optional.of(ticket));
        given(documentService.updateDocument(eq("B1"), eq("D1"), any())).willReturn(BookingDocumentResponse.builder().id("D1").build());
    }

    private BookingDocumentCreateRequest edited() {
        ArgumentCaptor<BookingDocumentCreateRequest> edit = ArgumentCaptor.forClass(BookingDocumentCreateRequest.class);
        verify(documentService).updateDocument(eq("B1"), eq("D1"), edit.capture());
        return edit.getValue();
    }

    @Test
    void theTicketTakesItsNewDatesAndFareThroughTheVoucherEditAndTheActivitySaysOldAndNew() {
        VoucherLeg out = leg("del", "dxb", JAN20).toBuilder().flightNumber("EK 511").departTime("09:30").build();
        BookingDocumentResponse saved = service.reissue("B1", "D1", request(out, leg("DXB", "DEL", LocalDate.of(2027, 1, 18)))
                .referenceNumber(" XYZ789 ").vendorId("V2").reason(" Client moved the trip ").build());

        assertThat(saved.getId()).isEqualTo("D1");
        BookingDocumentCreateRequest edit = edited();
        assertThat(edit.getNetCost()).isEqualByComparingTo("12500");
        assertThat(edit.getMarkupMode()).isEqualTo(MarkupMode.FLAT);
        assertThat(edit.getMarkupValue()).isEqualByComparingTo("1500");
        assertThat(edit.getReferenceNumber()).isEqualTo("XYZ789");
        assertThat(edit.getVendorId()).isEqualTo("V2");
        assertThat(edit.getNotes()).isEqualTo("Window");
        assertThat(edit.getTravellers()).extracting(VoucherTraveller::getMemberId).containsExactly("M1");
        // the route stays the ticket's own spelling; the new flight and time come with the new date
        assertThat(edit.getLegs().get(0)).extracting(VoucherLeg::getFrom, VoucherLeg::getTo, VoucherLeg::getTravelDate, VoucherLeg::getFlightNumber,
                VoucherLeg::getDepartTime).containsExactly("DEL", "DXB", JAN20, "EK 511", "09:30");
        assertThat(edit.getLegs().get(1).getReturnFlight()).isTrue();
        verify(activityService).record("B1", "TICKET_REISSUED", "Reissued ticket ABC123: DEL → DXB 12 Jan → 20 Jan; PNR ABC123 → XYZ789; "
                + "purchase ₹10,000.00 → ₹12,500.00; selling ₹11,000.00 → ₹14,000.00 (Client moved the trip)");
        // the booking's own travel date follows (boarding passes, the list and Cancellations read it); History says so
        assertThat(booking.getJourneyDate()).isEqualTo(JAN20);
        assertThat(booking.getDepartureDate()).isEqualTo(JAN20);
        assertThat(booking.getReturnDate()).isEqualTo(LocalDate.of(2027, 1, 18));
        verify(bookingRepository).save(booking);
        ArgumentCaptor<List<com.voyra.crm.dto.AuditChange>> audit = ArgumentCaptor.forClass(List.class);
        verify(bookingService).auditVoucher(eq(booking), audit.capture());
        assertThat(audit.getValue()).extracting(com.voyra.crm.dto.AuditChange::getField, com.voyra.crm.dto.AuditChange::getOldValue,
                com.voyra.crm.dto.AuditChange::getNewValue).containsExactly(
                org.assertj.core.groups.Tuple.tuple("Voucher ABC123: travel dates", "12 Jan, 18 Jan", "20 Jan, 18 Jan"),
                org.assertj.core.groups.Tuple.tuple("journeyDate", "2027-01-12", "2027-01-20"));
    }

    @Test
    void aBlankPnrAndSupplierKeepTheTicketsAndAForeignPurchaseStaysInItsCurrency() {
        ticket.setPurchaseCurrency("AED");
        ticket.setPurchaseRate(d("22.75"));
        ticket.setNetCost(null);
        ticket.setSellingPrice(null);
        service.reissue("B1", "D1", request(leg("DEL", "DXB", JAN20), leg("DXB", "DEL", JAN20))
                .purchasePrice(d("500")).sellingPrice(d("12000")).referenceNumber(" ").vendorId(" ").reason(" ").build());

        BookingDocumentCreateRequest edit = edited();
        assertThat(edit.getPurchaseCurrency()).isEqualTo("AED");
        assertThat(edit.getPurchasePrice()).isEqualByComparingTo("500");
        assertThat(edit.getMarkupValue()).isEqualByComparingTo("625.00"); // 12000 - 500 x 22.75
        assertThat(edit.getReferenceNumber()).isEqualTo("ABC123");
        assertThat(edit.getVendorId()).isEqualTo("V1");
        verify(activityService).record("B1", "TICKET_REISSUED", "Reissued ticket ABC123: DEL → DXB 12 Jan → 20 Jan, DXB → DEL 18 Jan → 20 Jan; "
                + "purchase ₹0.00 → ₹11,375.00; selling ₹0.00 → ₹12,000.00");
        assertThat(booking.getJourneyDate()).isEqualTo(JAN20);
        assertThat(booking.getReturnDate()).isEqualTo(JAN20);
    }

    @Test
    void aForeignTicketWithoutARateIsPricedInBase() {
        ticket.setPurchaseCurrency("AED");
        service.reissue("B1", "D1", request(leg("DEL", "DXB", JAN20), leg("DXB", "DEL", LocalDate.of(2027, 1, 18))).build());
        assertThat(edited().getNetCost()).isEqualByComparingTo("12500");
        ticket.setPurchaseRate(BigDecimal.ZERO);
        service.reissue("B1", "D1", request(leg("DEL", "DXB", JAN20), leg("DXB", "DEL", LocalDate.of(2027, 1, 18))).build());
    }

    @Test
    void anOldFlightWithoutADateReadsAsADash() {
        ticket.setLegs(List.of(leg("DEL", "DXB", null)));
        ticket.setReferenceNumber(null);
        service.reissue("B1", "D1", request(leg("DEL", "DXB", JAN20)).build());
        verify(activityService).record(eq("B1"), eq("TICKET_REISSUED"), org.mockito.ArgumentMatchers.startsWith("Reissued ticket : DEL → DXB - → 20 Jan;"));
    }

    @Test
    void onlyAConfirmedFlightYouLoggedIsReissued() {
        booking.setType(BookingType.HOTEL);
        assertRefused("NOT_REISSUABLE");
        booking.setType(BookingType.FLIGHT);
        booking.setPlatformBookingId("PB1");
        assertRefused("NOT_REISSUABLE");
        booking.setPlatformBookingId(null);
        booking.setBookingStatus(BookingStatus.PENDING);
        assertRefused("NOT_REISSUABLE");
        booking.setBookingStatus(BookingStatus.COMPLETED);
        service.reissue("B1", "D1", request(leg("DEL", "DXB", JAN20), leg("DXB", "DEL", JAN20)).build());
        verify(documentService).updateDocument(eq("B1"), eq("D1"), any());
    }

    @Test
    void anInvoicedOrDraftedTicketIsRefused() {
        given(bookingService.invoiced("B1")).willReturn(new InvoiceLineSource.Invoiced(d("11000"), Set.of("D1"), null));
        assertRefused("ALREADY_INVOICED");
        given(bookingService.invoiced("B1")).willReturn(new InvoiceLineSource.Invoiced(BigDecimal.ZERO, Set.of(), null));
        given(bookingService.draftVoucherIds("B1")).willReturn(Set.of("D1"));
        assertRefused("ON_DRAFT_INVOICE");
    }

    private void assertRefused(String code) {
        assertThatThrownBy(() -> service.reissue("B1", "D1", request(leg("DEL", "DXB", JAN20), leg("DXB", "DEL", JAN20)).build()))
                .isInstanceOfSatisfying(BookingConflictException.class, e -> assertThat(e.getCode()).isEqualTo(code));
        verify(documentService, never()).updateDocument(anyString(), anyString(), any());
    }

    @Test
    void theRouteDatesAndPricesAreChecked() {
        given(documentRepository.findByIdAndBookingId("D9", "B1")).willReturn(Optional.empty());
        assertThatThrownBy(() -> service.reissue("B1", "D9", request(leg("DEL", "DXB", JAN20)).build()))
                .isInstanceOf(com.voyra.crm.exception.NotFoundException.class).hasMessage("Voucher not found: D9");
        given(documentRepository.findByIdAndBookingId("D2", "B1")).willReturn(Optional.of(
                BookingDocument.builder().id("D2").docType(BookingDocumentType.ANCILLARY).build()));
        assertBad("D2", request(leg("DEL", "DXB", JAN20)), "Only an e-ticket can be reissued");

        String route = "A reissue keeps the route - change the dates, flights and times only";
        assertBad("D1", request(leg("DEL", "DXB", JAN20)), route);
        assertBad("D1", request(leg("DEL", "BOM", JAN20), leg("DXB", "DEL", JAN20)), route);
        assertBad("D1", request(leg("DEL", "DXB", JAN20), leg("DXB", "BOM", JAN20)), route);
        assertBad("D1", request(leg(null, "DXB", JAN20), leg("DXB", "DEL", JAN20)), route);
        assertBad("D1", request(leg("DEL", "DXB", JAN20), leg("DXB", "DEL", null)), "Give every flight its travel date");
        assertBad("D1", request(leg("DEL", "DXB", JAN12), leg("DXB", "DEL", LocalDate.of(2027, 1, 18))), "Change at least one travel date");
        assertBad("D1", request(leg("DEL", "DXB", JAN20), leg("DXB", "DEL", JAN20)).sellingPrice(d("12499.99")),
                "The selling price can't be below the purchase price");

        ticket.setLegs(null);
        assertBad("D1", request(leg("DEL", "DXB", JAN20)), route);
        ticket.setLegs(List.of(leg(null, "DXB", JAN12)));
        assertBad("D1", request(leg("DEL", "DXB", JAN20)), route);
        service.reissue("B1", "D1", request(leg(null, "DXB", JAN20)).build());
        verify(documentService).updateDocument(eq("B1"), eq("D1"), any());
    }

    private void assertBad(String documentId, TicketReissueRequest.TicketReissueRequestBuilder request, String message) {
        assertThatThrownBy(() -> service.reissue("B1", documentId, request.build()))
                .isInstanceOf(IllegalArgumentException.class).hasMessage(message);
    }

    @Test
    void bookingDatesMoveOnlyWhenTheyWereTheTicketsOldOnes() {
        // a connecting ticket whose last flight is the booking's return date, without the return flag
        VoucherLeg first = leg("DEL", "BOM", JAN12);
        VoucherLeg last = leg("BOM", "DXB", LocalDate.of(2027, 1, 18));
        VoucherLeg flaggedBack = leg("DXB", "DEL", LocalDate.of(2027, 1, 25));
        flaggedBack.setReturnFlight(true);
        ticket.setLegs(List.of(first, last, flaggedBack));
        booking.setJourneyDate(LocalDate.of(2027, 1, 1));
        service.reissue("B1", "D1", request(leg("DEL", "BOM", JAN20), leg("BOM", "DXB", JAN20), leg("DXB", "DEL", LocalDate.of(2027, 1, 26))).build());
        assertThat(booking.getJourneyDate()).isEqualTo(LocalDate.of(2027, 1, 1)); // not the ticket's old date: left alone
        assertThat(booking.getReturnDate()).isEqualTo(JAN20);
    }
}
