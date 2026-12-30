package com.voyra.crm.service;

import com.voyra.crm.dto.BookingDocumentCreateRequest;
import com.voyra.crm.dto.BookingDocumentResponse;
import com.voyra.crm.entity.Booking;
import com.voyra.crm.entity.BookingDocument;
import com.voyra.crm.enums.LeadTimelineEventType;
import com.voyra.crm.repository.BookingDocumentRepository;
import com.voyra.crm.security.SecurityContextUtil;
import com.voyra.crm.util.UniqueIdResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Voucher documents attached to a booking - an e-ticket, a hotel voucher, an insurance
 * certificate - several per booking, each with its own reference and file. Mirrors
 * the retired LeadVoucherService's discipline exactly: {@code addDocument} is transactional;
 * {@code attachFile}/{@code downloadFile}/{@code deleteDocument} are not, because storing or
 * retrieving a file is object storage work blueprint §8.6 forbids inside a transaction.
 * {@code fileKey} is opaque and never leaves this service.

 */
@Service
@RequiredArgsConstructor
@Slf4j
public class BookingDocumentService {

    private static final String DOCUMENT_FILE_CATEGORY = "booking-documents";

    private final BookingDocumentRepository bookingDocumentRepository;
    private final BookingService bookingService;
    private final LeadTimelineService leadTimelineService;
    private final FileStorageService fileStorageService;
    private final BaseCurrency baseCurrency;
    private final InvoiceLineSource invoiceLineSource;
    private final com.voyra.crm.repository.MemberRepository memberRepository;

    @Transactional
    public BookingDocumentResponse addDocument(String bookingId, BookingDocumentCreateRequest request) {
        Booking booking = bookingService.lockForVoucher(bookingId);
        BookingService.checkVoucherWrite(booking, request.getDocType());
        String base = baseCurrency.code();
        com.voyra.crm.util.FxMath.Pricing pricing = com.voyra.crm.util.FxMath.resolve(request, base);
        if (booking.getBookingStatus() == com.voyra.crm.enums.BookingStatus.CANCELLED
                && (nz(pricing.netCost()).signum() > 0 || request.getMarkupMode() != null)) {
            throw new IllegalStateException("This booking is cancelled - a voucher can't add cost or price to it");
        }

        BookingDocument document = BookingDocument.builder()
                .id(UniqueIdResolver.resolve(bookingDocumentRepository::existsById))
                .bookingId(bookingId)
                .docType(request.getDocType())
                .referenceNumber(request.getReferenceNumber())
                .issuedDate(request.getIssuedDate())
                .notes(request.getNotes())
                .netCost(nz(pricing.netCost()))
                .details(com.voyra.crm.util.VoucherDetails.clean(booking.getType(), request.getDetails()))
                .markupMode(request.getMarkupMode())
                .markupValue(pricing.markupValue())
                .createdAt(LocalDateTime.now())
                .createdBy(currentUserId())
                .build();
        applyTrip(booking, document, request);
        applyTripType(booking, request.getInternationalTrip());
        applySellingCurrency(booking, request.getSellingCurrency(), request.getSellingRate());
        document.keepForeign(pricing, base);
        java.math.BigDecimal priceBefore = booking.getSellingPrice();
        bookingService.applyVoucher(booking, document, request.getVendorId(), Boolean.TRUE.equals(request.getOverrideCreditLimit()));
        // refuse only a voucher that lowers the price below what is invoiced (invoiced can exceed the price, e.g. cancellation charges)
        if (booking.getSellingPrice().compareTo(bookingService.invoicedPrice(bookingId)) < 0
                && booking.getSellingPrice().compareTo(priceBefore) < 0) {
            throw new IllegalStateException("This voucher's price is already invoiced - it can't go below that");
        }
        applyPayment(document, request);
        bookingDocumentRepository.save(document);
        bookingService.syncReference(booking, null);
        bookingService.auditVoucher(booking, List.of(com.voyra.crm.dto.AuditChange.builder().field("Voucher added")
                .newValue(BookingService.voucherSummary(document)).build()));

        if (booking.getLeadId() != null) {
            leadTimelineService.record(booking.getLeadId(), booking.getServiceId(),
                    LeadTimelineEventType.BOOKING_DOCUMENT_ADDED,
                    request.getDocType() + " added to " + booking.getDestination() + " booking");
        }
        log.info("Booking document added: bookingId={}, documentId={}", bookingId, document.getId());
        return toResponse(document);
    }

    /** Text fields change in place; a changed cost, markup or supplier takes the old money back and books the new. */
    @Transactional
    public BookingDocumentResponse updateDocument(String bookingId, String documentId, BookingDocumentCreateRequest request) {
        Booking booking = bookingService.lockForVoucher(bookingId);
        BookingDocument document = bookingDocumentRepository.findByIdAndBookingId(documentId, bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Document not found: " + documentId));
        BookingService.checkVoucherWrite(booking, document.getDocType(), request.getDocType());
        bookingService.assertNotInvoiced(document);
        java.util.Map<String, String> before = BookingService.voucherSnapshot(document);
        String oldReference = document.getReferenceNumber();
        document.setDocType(request.getDocType());
        document.setDetails(com.voyra.crm.util.VoucherDetails.clean(booking.getType(), request.getDetails()));
        applyTrip(booking, document, request);
        applyTripType(booking, request.getInternationalTrip());
        applySellingCurrency(booking, request.getSellingCurrency(), request.getSellingRate());
        document.setReferenceNumber(request.getReferenceNumber());
        document.setIssuedDate(request.getIssuedDate());
        document.setNotes(request.getNotes());
        String vendorId = request.getVendorId() != null && !request.getVendorId().isBlank() ? request.getVendorId() : booking.getVendorId();
        String base = baseCurrency.code();
        com.voyra.crm.util.FxMath.Pricing pricing = com.voyra.crm.util.FxMath.resolve(request, base);
        // The edited figures on a scratch voucher: what the commission and the bill would become. The accountant's
        // breakdown and commission stay while the purchase price does; a new price clears them, to be entered again.
        BookingDocument priced = BookingDocument.builder().netCost(nz(pricing.netCost())).build();
        priced.keepForeign(pricing, base);
        if (java.util.Objects.equals(priced.getPurchaseCurrency(), document.getPurchaseCurrency()) && gross(priced).compareTo(gross(document)) == 0) {
            priced.setCharges(document.getCharges());
            BookingService.applyCommission(priced, document.getCommissionMode(), document.getCommissionValue(), document.getSupplierTdsRate());
        }
        boolean moneyChanged = nz(pricing.netCost()).compareTo(nz(document.getNetCost())) != 0
                || nz(priced.getCommission()).compareTo(nz(document.getCommission())) != 0
                || nz(priced.getSupplierTds()).compareTo(nz(document.getSupplierTds())) != 0
                || request.getMarkupMode() != document.getMarkupMode()
                || nz(pricing.markupValue()).compareTo(nz(document.getMarkupValue())) != 0
                || !java.util.Objects.equals(vendorId, document.getVendorId())
                // Same base cost, other currency or rate: the supplier bill is in that currency, so it moves too.
                || !java.util.Objects.equals(priced.getPurchaseCurrency(), document.getPurchaseCurrency())
                || nz(priced.getPurchaseRate()).compareTo(nz(document.getPurchaseRate())) != 0;
        if (moneyChanged) {
            if (booking.getBookingStatus() == com.voyra.crm.enums.BookingStatus.CANCELLED) {
                throw new IllegalStateException("This booking is cancelled - a voucher's cost or price can't change");
            }
            bookingService.reverseVoucher(booking, document, false);
            document.setSupplierInvoiceId(null);
            document.setNetCost(nz(pricing.netCost()));
            document.setMarkupMode(request.getMarkupMode());
            document.setMarkupValue(pricing.markupValue());
            document.keepForeign(pricing, base);
            copyCommission(priced, document);
            bookingService.applyVoucher(booking, document, request.getVendorId(), Boolean.TRUE.equals(request.getOverrideCreditLimit()));
            if (booking.getSellingPrice().compareTo(bookingService.invoicedPrice(bookingId)) < 0) {
                throw new IllegalStateException("This voucher's price is already invoiced - it can't go below that");
            }
        }
        document.setCharges(priced.getCharges());
        copyCommission(priced, document);
        applyPayment(document, request);
        bookingDocumentRepository.save(document);
        bookingService.syncReference(booking, oldReference);
        bookingService.auditVoucher(booking, BookingService.voucherChanges(document, before));
        log.info("Booking document edited: bookingId={}, documentId={}, moneyChanged={}", bookingId, documentId, moneyChanged);
        return toResponse(document);
    }

    /**
     * The accountant's fare breakdown of a voucher and its supplier's commission. The breakdown must add up to the
     * purchase price the agent entered, so the voucher's money stays as it is; it may change while the voucher waits
     * on a draft invoice (which picks it up) but not once invoiced. The commission moves the booking's profit and
     * the voucher's still-unapproved supplier bill.
     */
    @Transactional
    public BookingDocumentResponse setCharges(String bookingId, String documentId, com.voyra.crm.dto.VoucherChargesRequest request) {
        Booking booking = bookingService.lockForVoucher(bookingId);
        BookingDocument document = bookingDocumentRepository.findByIdAndBookingId(documentId, bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Document not found: " + documentId));
        BookingService.checkVoucherWrite(booking, document.getDocType());
        java.util.Map<String, java.math.BigDecimal> charges = com.voyra.crm.util.VoucherCharges.clean(request.getCharges());
        // Its commission is the supplier bill's business and may still change; the breakdown is printed on the invoice.
        if (bookingService.invoiced(bookingId).covers(document) && !com.voyra.crm.util.VoucherCharges.same(charges, document.getCharges())) {
            throw new IllegalStateException("This voucher is already invoiced - its fare breakdown is on the invoice");
        }
        java.math.BigDecimal total = com.voyra.crm.util.VoucherCharges.total(charges);
        if (charges != null && total.compareTo(gross(document)) != 0) {
            throw new IllegalArgumentException("The breakdown adds up to " + total.toPlainString()
                    + "; the voucher's purchase price is " + gross(document).setScale(2, java.math.RoundingMode.HALF_UP).toPlainString());
        }
        BookingDocument priced = BookingDocument.builder().netCost(document.getNetCost()).purchasePrice(document.getPurchasePrice())
                .purchaseRate(document.getPurchaseRate()).charges(charges).build();
        BookingService.applyCommission(priced, request.getCommissionMode(), request.getCommissionValue(), request.getSupplierTdsRate());
        bookingService.changeCommission(booking, document, priced);
        document.setCharges(charges);
        copyCommission(priced, document);
        bookingDocumentRepository.save(document);
        invoiceLineSource.refreshDraftCharges(document);
        log.info("Voucher fare breakdown set: bookingId={}, documentId={}, commission={}", bookingId, documentId, document.getCommission());
        return toResponse(document);
    }

    /** A voucher's markup set on its draft invoice (client request 2026-12-30): flat, in base; see {@link BookingService#changeMarkup}. */
    @Transactional
    public BookingDocumentResponse setMarkup(String bookingId, String documentId, java.math.BigDecimal markup) {
        if (markup == null || markup.signum() < 0 || markup.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException("Enter a markup of 0 or more, with at most 2 decimals");
        }
        Booking booking = bookingService.lockForVoucher(bookingId);
        BookingDocument document = bookingDocumentRepository.findByIdAndBookingId(documentId, bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Document not found: " + documentId));
        BookingService.checkVoucherWrite(booking, document.getDocType());
        if (bookingService.invoiced(bookingId).covers(document)) {
            throw new IllegalStateException("This voucher is already invoiced - its price is on the invoice");
        }
        java.util.Map<String, String> before = BookingService.voucherSnapshot(document);
        bookingService.changeMarkup(booking, document, markup);
        bookingDocumentRepository.save(document);
        bookingService.auditVoucher(booking, BookingService.voucherChanges(document, before));
        log.info("Voucher markup set: bookingId={}, documentId={}, markup={}", bookingId, documentId, markup);
        return toResponse(document);
    }

    @Transactional(readOnly = true)
    public List<BookingDocumentResponse> listForBooking(String bookingId) {
        bookingService.findAccessibleBooking(bookingId);
        InvoiceLineSource.Invoiced invoiced = bookingService.invoiced(bookingId);
        java.util.Set<String> onDraft = bookingService.draftVoucherIds(bookingId);
        List<BookingDocument> docs = bookingDocumentRepository.findByBookingIdOrderBySortOrderAsc(bookingId);
        java.util.Set<String> approvedBills = bookingService.approvedBillIds(docs);
        return docs.stream().map(d -> BookingService.toDocumentResponse(d, invoiced, onDraft, approvedBills)).toList();
    }

    /** Not {@code @Transactional} - see class javadoc. */
    public void deleteDocument(String bookingId, String documentId) {
        // Soft delete: the row is marked and the stored file is kept.
        bookingService.removeVoucher(bookingId, documentId);
        log.info("Booking document removed: bookingId={}, documentId={}", bookingId, documentId);
    }

    /** Not {@code @Transactional} - see class javadoc. */
    public BookingDocumentResponse attachFile(String bookingId, String documentId, MultipartFile file) {
        Booking booking = bookingService.findAccessibleBooking(bookingId);
        BookingDocument document = bookingDocumentRepository.findByIdAndBookingId(documentId, bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Document not found: " + documentId));
        BookingService.checkVoucherWrite(booking, document.getDocType());

        String tenantId = SecurityContextUtil.getCurrentUserOrThrow().tenantId();
        String fileKey = fileStorageService.store(tenantId, DOCUMENT_FILE_CATEGORY, documentId, file);

        document.setFileKey(fileKey);
        document.setFileName(file.getOriginalFilename());
        document.setContentType(file.getContentType());
        bookingDocumentRepository.save(document);
        log.info("Booking document file attached: bookingId={}, documentId={}", bookingId, documentId);
        return toResponse(document);
    }

    /** Not {@code @Transactional} - see class javadoc. */
    public BookingDocumentFileContent downloadFile(String bookingId, String documentId) {
        // Anyone who can see the booking can open its uploaded voucher, paid or not.
        bookingService.findAccessibleBooking(bookingId);
        BookingDocument document = bookingDocumentRepository.findByIdAndBookingId(documentId, bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Document not found: " + documentId));
        if (document.getFileKey() == null) {
            throw new IllegalArgumentException("No file attached to this document");
        }
        Resource resource = fileStorageService.retrieve(document.getFileKey());
        return new BookingDocumentFileContent(resource, document.getFileName(), document.getContentType());
    }

    /** Not a DTO - never serialized to JSON, only unpacked into a binary response by the controller. */
    public record BookingDocumentFileContent(Resource resource, String filename, String contentType) {
    }

    private String currentUserId() {
        return SecurityContextUtil.getCurrentUserOrThrow().userId();
    }

    /** How the supplier was paid (record only): bank transfer, card, UPI or cash, and its UTR; both optional. */
    static final java.util.Set<com.voyra.crm.enums.PaymentMode> VOUCHER_PAYMENT_MODES = java.util.EnumSet.of(
            com.voyra.crm.enums.PaymentMode.BANK_TRANSFER, com.voyra.crm.enums.PaymentMode.CARD,
            com.voyra.crm.enums.PaymentMode.UPI, com.voyra.crm.enums.PaymentMode.CASH);

    private static void applyPayment(BookingDocument document, BookingDocumentCreateRequest request) {
        if (request.getPaymentMode() != null && !VOUCHER_PAYMENT_MODES.contains(request.getPaymentMode())) {
            throw new com.voyra.crm.exception.FieldValidationException("paymentMode", "Pick bank transfer, card, UPI or cash");
        }
        document.setPaymentMode(request.getPaymentMode());
        document.setPaymentRef(trimmed(request.getPaymentRef()));
        document.setPaymentBank(trimmed(request.getPaymentBank()));
    }

    private static String trimmed(String value) {
        String v = value == null ? null : value.trim();
        return v == null || v.isEmpty() ? null : v;
    }

    private BookingDocumentResponse toResponse(BookingDocument d) {
        return BookingService.toDocumentResponse(d, bookingService.invoiced(d.getBookingId()),
                bookingService.draftVoucherIds(d.getBookingId()), bookingService.approvedBillIds(List.of(d)));
    }

    /** What the supplier charges, in the purchase currency - the figure the breakdown adds up to. */
    /**
     * An ancillary (client round 2026-11-22) is a flight's paid add-on - a seat, a meal, extra baggage - for the
     * travellers it names; it has no flights of its own.
     */
    private void applyAncillary(Booking booking, BookingDocument document, BookingDocumentCreateRequest request) {
        if (booking.getType() != com.voyra.crm.enums.BookingType.FLIGHT) {
            throw new IllegalArgumentException("Ancillaries go on a flight booking");
        }
        String kind = document.getDetails() == null ? null : document.getDetails().get("ancillaryKind");
        if (kind == null || !ANCILLARY_KINDS.contains(kind)) {
            throw new com.voyra.crm.exception.FieldValidationException("ancillaryKind", "Pick seat, meal, extra baggage or other");
        }
        List<String> ids = travellerIds(request);
        if (ids.isEmpty()) {
            throw new IllegalArgumentException("Pick who the add-on is for");
        }
        document.setTravellers(snapshot(booking, ids, booking.getJourneyDate()));
        document.setLegs(null);
    }

    private static List<String> travellerIds(BookingDocumentCreateRequest request) {
        return request.getTravellers() == null ? List.of() : request.getTravellers().stream()
                .map(com.voyra.crm.dto.VoucherTraveller::getMemberId).filter(id -> id != null && !id.isBlank()).distinct().toList();
    }

    /** The client's own active members, as the voucher names them, each typed by age on {@code on}. */
    private List<com.voyra.crm.dto.VoucherTraveller> snapshot(Booking booking, List<String> ids, java.time.LocalDate on) {
        return ids.stream().map(id -> {
            com.voyra.crm.entity.Member m = memberRepository.findByMemberIdAndClientId(id, booking.getClientId())
                    .filter(x -> Boolean.TRUE.equals(x.getIsActive()))
                    .orElseThrow(() -> new IllegalArgumentException("That traveller isn't one of this client's members"));
            return com.voyra.crm.dto.VoucherTraveller.builder().memberId(id).name(m.getName())
                    .paxType(com.voyra.crm.util.PaxTypeCalculator.paxTypeAt(m.getDob(), on)).build();
        }).toList();
    }

    private static final java.util.Set<String> ANCILLARY_KINDS = java.util.Set.of("SEAT", "MEAL", "BAGGAGE", "OTHER");

    /**
     * An air ticket names its travellers - the client's own members, snapshotted as the ticket names them -
     * and its flights, from which its flat flight details are worked out. A hotel or transfer voucher may name its guests
     * (client 27 Nov), as may any voucher of a Miscellaneous booking (client 2026-12-10); any other voucher carries neither.
     */
    private void applyTrip(Booking booking, BookingDocument document, BookingDocumentCreateRequest request) {
        if (request.getDocType() == com.voyra.crm.enums.BookingDocumentType.ANCILLARY) {
            applyAncillary(booking, document, request);
            return;
        }
        if (request.getDocType() == com.voyra.crm.enums.BookingDocumentType.HOTEL_VOUCHER
                || request.getDocType() == com.voyra.crm.enums.BookingDocumentType.TRANSFER_VOUCHER
                || booking.getType() == com.voyra.crm.enums.BookingType.MISCELLANEOUS) {
            List<String> guests = travellerIds(request);
            document.setTravellers(guests.isEmpty() ? null : snapshot(booking, guests, booking.getJourneyDate()));
            document.setLegs(null);
            return;
        }
        if (booking.getType() != com.voyra.crm.enums.BookingType.FLIGHT
                || request.getDocType() != com.voyra.crm.enums.BookingDocumentType.E_TICKET) {
            document.setTravellers(null);
            document.setLegs(null);
            return;
        }
        List<com.voyra.crm.dto.VoucherLeg> legs = com.voyra.crm.util.VoucherTrip.cleanLegs(request.getLegs());
        List<String> ids = travellerIds(request);
        com.voyra.crm.util.VoucherTrip.check(ids.size(), legs);
        // a traveller whose part of the ticket was cancelled stays cancelled through any later edit
        java.util.Set<String> cancelled = document.getTravellers() == null ? java.util.Set.of() : document.getTravellers().stream()
                .filter(t -> Boolean.TRUE.equals(t.getCancelled())).map(com.voyra.crm.dto.VoucherTraveller::getMemberId)
                .collect(java.util.stream.Collectors.toSet());
        document.setTravellers(snapshot(booking, ids, com.voyra.crm.util.VoucherTrip.firstDate(legs)).stream()
                .map(t -> cancelled.contains(t.getMemberId()) ? t.toBuilder().cancelled(true).build() : t).toList());
        document.setLegs(legs);
        document.setDetails(com.voyra.crm.util.VoucherTrip.details(legs, document.getDetails()));
    }

    /**
     * A flight's Domestic / International, answered on its voucher. It picks the invoice series and title, so it
     * holds still once the booking is on a draft or issued invoice.
     */
    private void applyTripType(Booking booking, Boolean international) {
        // a Voyra booking's trip type is Voyra's ticket's: an extra voucher never moves it
        if (international == null || booking.getType() != com.voyra.crm.enums.BookingType.FLIGHT || booking.getPlatformBookingId() != null
                || international.equals(Boolean.TRUE.equals(booking.getInternationalTrip()))) {
            return;
        }
        if (onAnInvoice(booking)) {
            throw new IllegalStateException("This booking is already on an invoice as "
                    + (Boolean.TRUE.equals(booking.getInternationalTrip()) ? "International" : "Domestic")
                    + " - its trip type can't change");
        }
        booking.setInternationalTrip(international);
    }

    private boolean onAnInvoice(Booking booking) {
        return bookingService.invoiced(booking.getId()).any() || invoiceLineSource.draftOf(booking.getId()) != null;
    }

    /**
     * The currency the client is sold the booking in and its rate, asked on its voucher (client 2026-12-21). It is the whole
     * booking's, because the booking goes on one invoice, and like the trip type it holds still once on one. Show only: every
     * amount stays in base.
     */
    private void applySellingCurrency(Booking booking, String currency, java.math.BigDecimal rate) {
        if (currency == null) {
            return;
        }
        String code = currency.isBlank() || currency.equalsIgnoreCase(baseCurrency.code()) ? null : currency.toUpperCase(java.util.Locale.ROOT);
        if (code != null && rate == null) {
            throw new com.voyra.crm.exception.FieldValidationException("sellingRate", "Enter the rate: what 1 " + code + " is in " + baseCurrency.code());
        }
        java.math.BigDecimal next = code == null ? null : rate;
        boolean same = java.util.Objects.equals(code, booking.getSellingCurrency())
                && (next == null || booking.getSellingRate() != null && next.compareTo(booking.getSellingRate()) == 0);
        if (same) {
            return;
        }
        if (onAnInvoice(booking)) {
            throw new IllegalStateException("This booking is already on an invoice - its selling currency can't change");
        }
        booking.setSellingCurrency(code);
        booking.setSellingRate(next);
    }

    private static java.math.BigDecimal gross(BookingDocument d) {
        return d.getPurchasePrice() != null ? d.getPurchasePrice() : nz(d.getNetCost());
    }

    private static void copyCommission(BookingDocument from, BookingDocument to) {
        to.setCommissionMode(from.getCommissionMode());
        to.setCommissionValue(from.getCommissionValue());
        to.setSupplierTdsRate(from.getSupplierTdsRate());
        to.setCommission(from.getCommission());
        to.setSupplierTds(from.getSupplierTds());
        to.setCommissionInr(from.getCommissionInr());
    }

    private static java.math.BigDecimal nz(java.math.BigDecimal v) {
        return v != null ? v : java.math.BigDecimal.ZERO;
    }
}
