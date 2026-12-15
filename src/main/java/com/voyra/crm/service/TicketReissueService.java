package com.voyra.crm.service;

import com.voyra.crm.dto.BookingDocumentCreateRequest;
import com.voyra.crm.dto.BookingDocumentResponse;
import com.voyra.crm.dto.TicketReissueRequest;
import com.voyra.crm.dto.VoucherLeg;
import com.voyra.crm.entity.Booking;
import com.voyra.crm.entity.BookingDocument;
import com.voyra.crm.enums.BookingDocumentType;
import com.voyra.crm.enums.BookingStatus;
import com.voyra.crm.enums.BookingType;
import com.voyra.crm.exception.BookingConflictException;
import com.voyra.crm.repository.BookingDocumentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Reissues an agency-logged flight e-ticket (client 2026-12-15, owner ruling B): the ticket's flights take their new dates
 * (and flights or times), and the new purchase and selling price replace the old fare. It is the ordinary voucher edit, so
 * the supplier bill, the booking's money, the boarding-pass dates and the audit history follow; the booking's activity
 * gets one line with old and new. An invoiced ticket is refused: changing a billed fare needs Accounts' credit note first.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class TicketReissueService {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

    private final BookingService bookingService;
    private final BookingDocumentService documentService;
    private final BookingDocumentRepository documentRepository;
    private final BookingActivityService activityService;
    private final com.voyra.crm.repository.BookingRepository bookingRepository;

    @Transactional
    public BookingDocumentResponse reissue(String bookingId, String documentId, TicketReissueRequest request) {
        Booking booking = bookingService.lockForVoucher(bookingId);
        if (booking.getType() != BookingType.FLIGHT || booking.getPlatformBookingId() != null
                || (booking.getBookingStatus() != BookingStatus.CONFIRMED && booking.getBookingStatus() != BookingStatus.COMPLETED)) {
            throw new BookingConflictException("NOT_REISSUABLE",
                    "Only a confirmed flight you logged can be reissued; a Voyra booking is changed through Voyra", Map.of());
        }
        BookingDocument ticket = documentRepository.findByIdAndBookingId(documentId, bookingId)
                .orElseThrow(() -> new com.voyra.crm.exception.NotFoundException("Voucher not found: " + documentId));
        if (ticket.getDocType() != BookingDocumentType.E_TICKET) {
            throw new IllegalArgumentException("Only an e-ticket can be reissued");
        }
        if (bookingService.invoiced(bookingId).covers(ticket)) {
            throw new BookingConflictException("ALREADY_INVOICED",
                    "This ticket is invoiced - reissue it after Accounts raises a credit note", Map.of());
        }
        if (bookingService.draftVoucherIds(bookingId).contains(documentId)) {
            throw new BookingConflictException("ON_DRAFT_INVOICE",
                    "This ticket is on a draft invoice - delete that draft first to reissue it", Map.of());
        }
        List<VoucherLeg> old = ticket.getLegs() == null ? List.of() : ticket.getLegs();
        List<VoucherLeg> legs = request.getLegs();
        if (legs.size() != old.size() || !sameRoute(old, legs)) {
            throw new IllegalArgumentException("A reissue keeps the route - change the dates, flights and times only");
        }
        if (legs.stream().anyMatch(l -> l.getTravelDate() == null)) {
            throw new IllegalArgumentException("Give every flight its travel date");
        }
        List<String> moved = new ArrayList<>();
        for (int i = 0; i < legs.size(); i++) {
            if (!Objects.equals(old.get(i).getTravelDate(), legs.get(i).getTravelDate())) {
                moved.add(old.get(i).getFrom() + " → " + old.get(i).getTo() + " " + day(old.get(i)) + " → " + day(legs.get(i)));
            }
        }
        if (moved.isEmpty()) {
            throw new IllegalArgumentException("Change at least one travel date");
        }
        boolean foreign = ticket.getPurchaseCurrency() != null && ticket.getPurchaseRate() != null && ticket.getPurchaseRate().signum() > 0;
        BigDecimal purchase = foreign
                ? request.getPurchasePrice().multiply(ticket.getPurchaseRate()).setScale(2, RoundingMode.HALF_UP)
                : request.getPurchasePrice();
        if (request.getSellingPrice().compareTo(purchase) < 0) {
            throw new IllegalArgumentException("The selling price can't be below the purchase price");
        }

        BookingDocumentCreateRequest edit = PassengerCancellationService.lowered(ticket, purchase, request.getSellingPrice());
        if (foreign) {
            edit.setPurchasePrice(request.getPurchasePrice()); // as typed, in the ticket's currency
        }
        // the route stays the old ticket's; dates, airline, flight, cabin and times are the new ones
        List<VoucherLeg> kept = new ArrayList<>();
        for (int i = 0; i < legs.size(); i++) {
            kept.add(legs.get(i).toBuilder().from(old.get(i).getFrom()).to(old.get(i).getTo()).returnFlight(old.get(i).getReturnFlight()).build());
        }
        edit.setLegs(kept);
        String oldPnr = ticket.getReferenceNumber();
        String newPnr = blank(request.getReferenceNumber()) ? oldPnr : request.getReferenceNumber().trim();
        edit.setReferenceNumber(newPnr);
        if (!blank(request.getVendorId())) {
            edit.setVendorId(request.getVendorId());
        }
        BigDecimal oldPurchase = nz(ticket.getNetCost());
        BigDecimal oldSelling = nz(ticket.getSellingPrice());
        BookingDocumentResponse saved = documentService.updateDocument(bookingId, documentId, edit);
        moveBookingDates(bookingId, old, legs, oldPnr);

        activityService.record(bookingId, "TICKET_REISSUED", "Reissued ticket " + Objects.toString(oldPnr, "") + ": " + String.join(", ", moved)
                + (Objects.equals(oldPnr, newPnr) ? "" : "; PNR " + oldPnr + " → " + newPnr)
                + "; purchase " + money(oldPurchase) + " → " + money(purchase)
                + "; selling " + money(oldSelling) + " → " + money(request.getSellingPrice())
                + (blank(request.getReason()) ? "" : " (" + request.getReason().trim() + ")"));
        log.info("Ticket reissued: bookingId={}, documentId={}, flightsMoved={}", bookingId, documentId, moved.size());
        return saved;
    }

    /**
     * The booking's own travel and return dates follow the ticket when they were its old ones (boarding passes, the list
     * and Cancellations read them), and History records the new dates beside the money the voucher edit audits.
     */
    private void moveBookingDates(String bookingId, List<VoucherLeg> old, List<VoucherLeg> legs, String pnr) {
        Booking booking = bookingRepository.findById(bookingId).orElseThrow();
        List<com.voyra.crm.dto.AuditChange> changes = new ArrayList<>();
        changes.add(com.voyra.crm.dto.AuditChange.builder().field("Voucher " + Objects.toString(pnr, "") + ": travel dates")
                .oldValue(String.join(", ", old.stream().map(TicketReissueService::day).toList()))
                .newValue(String.join(", ", legs.stream().map(TicketReissueService::day).toList())).build());
        for (int i = 0; i < old.size(); i++) {
            java.time.LocalDate was = old.get(i).getTravelDate();
            java.time.LocalDate now = legs.get(i).getTravelDate();
            if (was == null || was.equals(now)) {
                continue;
            }
            if (!Boolean.TRUE.equals(old.get(i).getReturnFlight()) && was.equals(booking.getJourneyDate())) {
                changes.add(dateChange("journeyDate", booking.getJourneyDate(), now));
                booking.setJourneyDate(now);
                booking.setDepartureDate(now);
            } else if (was.equals(booking.getReturnDate())) {
                changes.add(dateChange("returnDate", booking.getReturnDate(), now));
                booking.setReturnDate(now);
            }
        }
        bookingRepository.save(booking);
        bookingService.auditVoucher(booking, changes);
    }

    private static com.voyra.crm.dto.AuditChange dateChange(String field, java.time.LocalDate from, java.time.LocalDate to) {
        return com.voyra.crm.dto.AuditChange.builder().field(field).oldValue(String.valueOf(from)).newValue(String.valueOf(to)).build();
    }

    private static boolean sameRoute(List<VoucherLeg> old, List<VoucherLeg> legs) {
        for (int i = 0; i < old.size(); i++) {
            if (!same(old.get(i).getFrom(), legs.get(i).getFrom()) || !same(old.get(i).getTo(), legs.get(i).getTo())) {
                return false;
            }
        }
        return true;
    }

    private static boolean same(String a, String b) {
        return a == null ? b == null : a.equalsIgnoreCase(b);
    }

    private static String day(VoucherLeg leg) {
        return leg.getTravelDate() == null ? "-" : DAY.format(leg.getTravelDate());
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String money(BigDecimal v) {
        return "₹" + String.format(Locale.ENGLISH, "%,.2f", v);
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
