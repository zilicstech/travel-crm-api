package com.voyra.crm.service;

import com.voyra.crm.dto.BookingDocumentCreateRequest;
import com.voyra.crm.dto.BookingDocumentResponse;
import com.voyra.crm.dto.TicketReissueRequest;
import com.voyra.crm.dto.TicketVersion;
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
    private final AuthorResolver authorResolver;
    private final com.voyra.crm.repository.VendorRepository vendorRepository;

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
        // a reissue may keep every date (a class change, client 2026-12-22) but must change something
        List<String> moved = new ArrayList<>();
        for (int i = 0; i < legs.size(); i++) {
            VoucherLeg was = old.get(i);
            VoucherLeg now = legs.get(i);
            List<String> what = new ArrayList<>();
            if (!Objects.equals(was.getTravelDate(), now.getTravelDate())) what.add(day(was) + " → " + day(now));
            change(what, "", was.getCabin(), now.getCabin());
            change(what, "airline ", was.getAirline(), now.getAirline());
            change(what, "flight ", was.getFlightNumber(), now.getFlightNumber());
            change(what, "departs ", was.getDepartTime(), now.getDepartTime());
            change(what, "arrives ", was.getArriveTime(), now.getArriveTime());
            if (!what.isEmpty()) moved.add(was.getFrom() + " → " + was.getTo() + " " + String.join(", ", what));
        }
        boolean legChanged = !moved.isEmpty();
        boolean foreign = ticket.getPurchaseCurrency() != null && ticket.getPurchaseRate() != null && ticket.getPurchaseRate().signum() > 0;
        BigDecimal purchase = foreign
                ? request.getPurchasePrice().multiply(ticket.getPurchaseRate()).setScale(2, RoundingMode.HALF_UP)
                : request.getPurchasePrice();
        if (request.getSellingPrice().compareTo(purchase) < 0) {
            throw new IllegalArgumentException("The selling price can't be below the purchase price");
        }

        String oldPnr = ticket.getReferenceNumber();
        String newPnr = blank(request.getReferenceNumber()) ? oldPnr : request.getReferenceNumber().trim();
        BigDecimal typedBefore = foreign ? ticket.getPurchasePrice() : ticket.getNetCost();
        boolean newVendor = !blank(request.getVendorId()) && !request.getVendorId().equals(ticket.getVendorId());
        String oldVendor = ticket.getVendorId();
        boolean changed = legChanged || !Objects.equals(oldPnr, newPnr) || newVendor
                || typedBefore == null || request.getPurchasePrice().compareTo(typedBefore) != 0
                || ticket.getSellingPrice() == null || request.getSellingPrice().compareTo(ticket.getSellingPrice()) != 0;
        if (!changed) {
            throw new IllegalArgumentException("Change something on the ticket - a date, class, flight, time, PNR, supplier or price");
        }
        AuthorResolver.AuthorInfo by = authorResolver.resolveCurrentAuthor();
        List<TicketVersion> history = new ArrayList<>(ticket.getReissueHistory() == null ? List.of() : ticket.getReissueHistory());
        history.add(new TicketVersion(java.time.LocalDateTime.now(), by.id(), by.name(), blank(request.getReason()) ? null : request.getReason().trim(),
                old, ticket.getTravellers(), oldPnr, ticket.getVendorId(), ticket.getPurchasePrice(), ticket.getPurchaseCurrency(),
                ticket.getNetCost(), ticket.getSellingPrice()));
        ticket.setReissueHistory(history); // saved by the voucher edit below, on this same managed row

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
        edit.setReferenceNumber(newPnr);
        if (!blank(request.getVendorId())) {
            edit.setVendorId(request.getVendorId());
        }
        BigDecimal oldPurchase = nz(ticket.getNetCost());
        BigDecimal oldSelling = nz(ticket.getSellingPrice());
        BookingDocumentResponse saved = documentService.updateDocument(bookingId, documentId, edit);
        moveBookingDates(bookingId, old, legs, oldPnr, moved);

        activityService.record(bookingId, "TICKET_REISSUED", "Reissued ticket " + Objects.toString(oldPnr, "") + ": "
                + (moved.isEmpty() ? "same flights" : String.join("; ", moved))
                + (Objects.equals(oldPnr, newPnr) ? "" : "; PNR " + oldPnr + " → " + newPnr)
                + (newVendor ? "; supplier " + vendorName(oldVendor) + " → " + vendorName(request.getVendorId()) : "")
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
    private void moveBookingDates(String bookingId, List<VoucherLeg> old, List<VoucherLeg> legs, String pnr, List<String> moved) {
        Booking booking = bookingRepository.findById(bookingId).orElseThrow();
        List<com.voyra.crm.dto.AuditChange> changes = new ArrayList<>();
        if (!moved.isEmpty()) { // the voucher edit audits money, PNR and supplier but not the flights
            changes.add(com.voyra.crm.dto.AuditChange.builder().field("Voucher " + Objects.toString(pnr, "") + ": flights")
                    .newValue(String.join("; ", moved)).build());
        }
        if (old.stream().map(VoucherLeg::getTravelDate).toList().equals(legs.stream().map(VoucherLeg::getTravelDate).toList())) {
            bookingService.auditVoucher(booking, changes);
            return; // same dates: nothing on the booking moves
        }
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

    private static void change(List<String> what, String label, String was, String now) {
        if (!Objects.equals(text(was), text(now))) what.add(label + text(was) + " → " + text(now));
    }

    private String vendorName(String id) {
        return id == null ? "-" : vendorRepository.findById(id).map(com.voyra.crm.entity.Vendor::getName).orElse(id);
    }

    private static String text(String s) {
        return blank(s) ? "-" : s.trim();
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
