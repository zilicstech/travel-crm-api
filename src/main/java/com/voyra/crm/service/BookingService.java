package com.voyra.crm.service;

import com.voyra.crm.dto.AccountingChangeAlertResponse;
import com.voyra.crm.dto.AuditChange;
import com.voyra.crm.dto.BookingCostComponentRequest;
import com.voyra.crm.dto.BookingCostComponentResponse;
import com.voyra.crm.dto.BookingCreateRequest;
import com.voyra.crm.dto.BookingDeadlineUpdateRequest;
import com.voyra.crm.dto.BookingDocumentResponse;
import com.voyra.crm.dto.BookingPassengerRequest;
import com.voyra.crm.dto.BookingPassengerResponse;
import com.voyra.crm.dto.BookingPaymentStatusUpdateRequest;
import com.voyra.crm.dto.BookingResponse;
import com.voyra.crm.dto.BookingSectorRequest;
import com.voyra.crm.dto.BookingSectorResponse;
import com.voyra.crm.dto.BookingStatusUpdateRequest;
import com.voyra.crm.dto.BookingUpdateRequest;
import com.voyra.crm.dto.PagedResponse;
import com.voyra.crm.entity.AccountingChangeAlert;
import com.voyra.crm.entity.Agent;
import com.voyra.crm.entity.Booking;
import com.voyra.crm.entity.BookingCostComponent;
import com.voyra.crm.entity.BookingDocument;
import com.voyra.crm.enums.BookingDocumentType;
import com.voyra.crm.entity.BookingPassenger;
import com.voyra.crm.entity.BookingSector;
import com.voyra.crm.entity.Client;
import com.voyra.crm.entity.LeadService;
import com.voyra.crm.entity.Tenant;
import com.voyra.crm.entity.Vendor;
import com.voyra.crm.enums.AuditEntityType;
import com.voyra.crm.enums.BookingStatus;
import com.voyra.crm.enums.BookingType;
import com.voyra.crm.enums.CreditNoteStatus;
import com.voyra.crm.enums.LeadTimelineEventType;
import com.voyra.crm.enums.MarkupMode;
import com.voyra.crm.enums.PaymentStatusSource;
import com.voyra.crm.enums.RefundState;
import com.voyra.crm.enums.ServiceType;
import com.voyra.crm.repository.AccountingChangeAlertRepository;
import com.voyra.crm.repository.AgentRepository;
import com.voyra.crm.repository.BookingCostComponentRepository;
import com.voyra.crm.repository.BookingDocumentRepository;
import com.voyra.crm.repository.BookingPassengerRepository;
import com.voyra.crm.repository.BookingRepository;
import com.voyra.crm.repository.BookingSectorRepository;
import com.voyra.crm.repository.ClientRepository;
import com.voyra.crm.repository.CreditNoteRepository;
import com.voyra.crm.repository.CustomerLedgerEntryRepository;
import com.voyra.crm.repository.FeedbackRepository;
import com.voyra.crm.repository.InvoiceRepository;
import com.voyra.crm.repository.LeadRepository;
import com.voyra.crm.repository.LeadServiceRepository;
import com.voyra.crm.repository.PaymentReceiptRepository;
import com.voyra.crm.repository.TenantRepository;
import com.voyra.crm.repository.VendorRepository;
import com.voyra.crm.repository.spec.BookingSpecifications;
import com.voyra.crm.security.CustomUserPrincipal;
import com.voyra.crm.security.SecurityContextUtil;
import com.voyra.crm.util.AuditSnapshot;
import com.voyra.crm.util.BookingAccessChecker;
import com.voyra.crm.util.MarginCalculator;
import com.voyra.crm.util.ServiceBookingTypeMapper;
import com.voyra.crm.util.TripRules;
import com.voyra.crm.util.UniqueIdResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
@RequiredArgsConstructor
@Slf4j
public class BookingService {

    /** The audited surface of a booking - read this array to know exactly what history records.
     *  Lead/service linkage and type are deliberately excluded - they never change after create. */
    private static final String[] AUDITED = {
            "pnr", "ticketNo", "airline", "supplier", "journeyDate", "returnDate", "tripType", "notes",
            "flightNumber", "flightFrom", "flightTo", "flightCabin", "flightDepartTime", "flightArriveTime", "flightArriveDate",
            "destination", "vendorId",
            "hotelConfirmationNo", "hotelName", "hotelCity", "hotelCountryCode", "hotelCheckIn", "hotelCheckOut",
            "hotelRoomType", "hotelBoardBasis", "hotelRooms",
            "visaApplicationNo", "visaCountry", "visaAppliedDate", "visaAppointmentDate", "visaIssuedDate",
            "transferVoucherNo", "transferVehicleType", "transferPickup", "transferDropoff",
            "transferDate", "transferTime", "miscCategory", "insuranceType", "insuranceFromCountry", "insurancePersons",
            "netCost", "sellingPrice", "profit", "bookingStatus", "paymentStatus", "cancelReason",
            "refundState", "refundAmount", "refundDueDate",
            "ticketingDeadline", "cancellationDeadline", "deadlineNote"
    };

    private final BookingRepository bookingRepository;
    private final BookingDocumentRepository bookingDocumentRepository;
    private final BookingPassengerRepository bookingPassengerRepository;
    private final BookingSectorRepository bookingSectorRepository;
    private final BookingCostComponentRepository bookingCostComponentRepository;
    private final AccountingChangeAlertRepository accountingChangeAlertRepository;
    private final VendorRepository vendorRepository;
    private final ClientRepository clientRepository;
    private final AgentRepository agentRepository;
    private final LeadServiceRepository leadServiceRepository;
    private final LeadRepository leadRepository;
    private final CreditNoteRepository creditNoteRepository;
    private final InvoiceRepository invoiceRepository;
    private final com.voyra.crm.repository.InvoiceLineItemRepository invoiceLineItemRepository;
    private final PaymentReceiptRepository paymentReceiptRepository;
    private final CustomerLedgerEntryRepository customerLedgerEntryRepository;
    private final FeedbackRepository feedbackRepository;
    private final AuditService auditService;
    private final LeadTimelineService leadTimelineService;
    private final ServiceInstanceService serviceInstanceService;
    private final ServiceBookingStatusSync serviceBookingStatusSync;
    private final SupplierInvoiceService supplierInvoiceService;
    private final ClientCreditService clientCreditService;
    private final org.springframework.transaction.support.TransactionTemplate transactionTemplate;
    private final com.voyra.crm.repository.SupplierInvoiceRepository supplierInvoiceRepository;
    private final com.voyra.crm.repository.SupplierPaymentRepository supplierPaymentRepository;
    private final TenantRepository tenantRepository;
    private final JournalService journalService;
    private final com.voyra.crm.repository.JournalEntryRepository journalEntryRepository;
    private final BaseCurrency baseCurrency;
    private final InvoiceLineSource invoiceLineSource;
    private final BookingAccountingSync bookingAccountingSync;
    private final AuthorResolver authorResolver;

    /** FRD US-ACC-6.1's example rate, used whenever an agency hasn't set its own in Settings. */
    private static final BigDecimal DEFAULT_LOW_MARGIN_THRESHOLD_PERCENT = BigDecimal.valueOf(8);

    @Transactional
    public BookingResponse createBooking(BookingCreateRequest request) {
        return toResponse(insertBooking(request, true));
    }

    /** @param announce false for a Voyra mirror: no credit check (already paid), no "booking logged" line, no service sync */
    private Booking insertBooking(BookingCreateRequest request, boolean announce) {
        // A pending booking is saved before it is booked with the supplier - the fare comes later.
        if (request.getNetCost() == null) request.setNetCost(BigDecimal.ZERO);
        if (request.getSellingPrice() == null) request.setSellingPrice(BigDecimal.ZERO);
        AuthorResolver.AuthorInfo owner = resolveOwningAgent(request.getAgentId());
        // The platform's mirror names the agent who issued the ticket; Voyra already checked they may book it.
        // The owner handles every service type, so only an agent's own types are checked.
        if ((request.getServiceId() == null || request.getServiceId().isBlank()) && !com.voyra.crm.security.SystemActor.isActive()
                && !owner.id().equals(SecurityContextUtil.getCurrentUserOrThrow().tenantId())) {
            assertAgentHandlesStandaloneType(request.getType(), owner.id());
        }
        if (announce) {
            clientCreditService.assertWithinLimit(request.getClientId(), request.getSellingPrice(),
                    Boolean.TRUE.equals(request.getOverrideCreditLimit()));
        }
        Client client = clientRepository.findById(request.getClientId())
                .orElseThrow(() -> new IllegalArgumentException("Client not found: " + request.getClientId()));

        LeadService service = null;
        if (request.getServiceId() != null && !request.getServiceId().isBlank()) {
            service = leadServiceRepository.findById(request.getServiceId())
                    .orElseThrow(() -> new IllegalArgumentException("Service not found: " + request.getServiceId()));
            // Same gate every other service mutation goes through - an agent who may log a
            // booking on this service is exactly an agent who may edit it.
            serviceInstanceService.assertEditAccess(service);
            BookingType expected = ServiceBookingTypeMapper.forService(service.getType());
            if (request.getType() != expected) {
                throw new IllegalArgumentException(
                        "type must be " + expected + " for a booking on a " + service.getType() + " service");
            }
        }
        // A standalone booking (no serviceId) can still name the lead it came from - the
        // only path this could previously never reach, which is what left an invoice's
        // lead traceability broken for every booking made from the Bookings tab rather than
        // a lead's own Service tab.
        String standaloneLeadId = null;
        if (service == null && request.getLeadId() != null && !request.getLeadId().isBlank()) {
            standaloneLeadId = leadRepository.findById(request.getLeadId())
                    .orElseThrow(() -> new IllegalArgumentException("Lead not found: " + request.getLeadId()))
                    .getId();
        }

        Booking.BookingBuilder builder = Booking.builder()
                .id(generateUniqueBookingId())
                .bookingNumber(bookingRepository.nextBookingNumber())
                .clientId(client.getId())
                .clientName(client.getName())
                .agentId(owner.id())
                .agentName(owner.name())
                .type(request.getType())
                .destination(request.getDestination())
                .pnr(request.getPnr())
                .ticketNo(request.getTicketNo())
                .airline(request.getAirline())
                .supplier(supplierName(request.getSupplier(), request.getVendorId()))
                .vendorId(request.getVendorId())
                .journeyDate(request.getJourneyDate())
                .returnDate(request.getReturnDate())
                .tripType(request.getTripType())
                .internationalTrip(Boolean.TRUE.equals(request.getInternationalTrip()))
                .notes(request.getNotes())
                .flightNumber(request.getFlightNumber())
                .flightFrom(request.getFlightFrom())
                .flightTo(request.getFlightTo())
                .flightCabin(request.getFlightCabin())
                .flightDepartTime(request.getFlightDepartTime())
                .flightArriveTime(request.getFlightArriveTime())
                .flightArriveDate(request.getFlightArriveDate())
                .hotelConfirmationNo(request.getHotelConfirmationNo())
                .hotelName(request.getHotelName())
                .hotelCity(request.getHotelCity())
                .hotelCountryCode(request.getHotelCountryCode())
                .hotelCheckIn(request.getHotelCheckIn())
                .hotelCheckOut(request.getHotelCheckOut())
                .hotelRoomType(request.getHotelRoomType())
                .hotelBoardBasis(request.getHotelBoardBasis())
                .hotelRooms(request.getHotelRooms())
                .visaApplicationNo(request.getVisaApplicationNo())
                .visaCountry(request.getVisaCountry())
                .visaAppliedDate(request.getVisaAppliedDate())
                .visaAppointmentDate(request.getVisaAppointmentDate())
                .visaIssuedDate(request.getVisaIssuedDate())
                .transferVoucherNo(request.getTransferVoucherNo())
                .transferVehicleType(request.getTransferVehicleType())
                .transferPickup(request.getTransferPickup())
                .transferDropoff(request.getTransferDropoff())
                .transferDate(request.getTransferDate())
                .transferTime(request.getTransferTime())
                .miscCategory(miscCategory(request.getType(), request.getMiscCategory()))
                .insuranceType(request.getType() == BookingType.INSURANCE ? request.getInsuranceType() : null)
                .insuranceFromCountry(request.getType() == BookingType.INSURANCE ? blankToNull(request.getInsuranceFromCountry()) : null)
                .insurancePersons(request.getType() == BookingType.INSURANCE ? request.getInsurancePersons() : null)
                .netCost(request.getNetCost())
                .sellingPrice(request.getSellingPrice())
                .markupMode(request.getMarkupMode())
                .markupValue(request.getMarkupValue())
                .profit(computeProfit(request.getSellingPrice(), request.getNetCost(), BigDecimal.ZERO))
                .bookingStatus(BookingStatus.PENDING)
                .paymentStatus(request.getPaymentStatus() != null ? request.getPaymentStatus()
                        : com.voyra.crm.enums.PaymentStatus.PENDING)
                .bookingDate(LocalDate.now())
                .createdDate(LocalDateTime.now())
                .createdBy(owner.id());

        if (service != null) {
            // Snapshotted from the service, never trusted from the request - leadId/serviceLabel/
            // serviceAgent* must always agree with the service actually loaded above.
            builder.leadId(service.getLeadId())
                    .serviceId(service.getId())
                    .serviceType(service.getType())
                    .serviceLabel(service.getLabel())
                    .serviceAgentId(service.getAssignedAgentId())
                    .serviceAgentName(service.getAssignedAgentName());
        } else if (standaloneLeadId != null) {
            builder.leadId(standaloneLeadId);
        }

        // who gave the booking to its agent, picked on New Booking (the same record the issue details keep)
        String assignedBy = blankToNull(request.getAssignedById());
        if (assignedBy != null) {
            builder.assignedById(assignedBy)
                    .assignedByName(personName(SecurityContextUtil.getCurrentUserOrThrow().tenantId(), assignedBy, "assignedById"));
        }

        Booking booking = builder.build();
        checkTrip(booking);
        booking.setDepartureDate(deriveDepartureDate(booking));
        bookingRepository.save(booking);
        if (request.getPassengers() != null) {
            replacePassengers(booking.getId(), request.getPassengers());
        }
        auditService.recordCreate(AuditEntityType.BOOKING, booking.getId(), labelFor(booking));

        if (service != null && announce) {
            announceLogged(booking, service);
        }

        log.info("Booking created: bookingId={}, agentId={}, serviceId={}", booking.getId(), owner.id(), request.getServiceId());
        return booking;
    }

    /** The lead hears a booking was logged on its service, and the service is marked booked by the booking's agent. */
    private void announceLogged(Booking booking, LeadService service) {
        leadTimelineService.record(service.getLeadId(), service.getId(), LeadTimelineEventType.BOOKING_LOGGED,
                labelOrType(booking) + " booking logged" + (booking.getPnr() != null ? " (" + booking.getPnr() + ")" : ""));
        serviceBookingStatusSync.onBookingLogged(service.getId(), booking.getAgentId(), booking.getAgentName());
        // logging on an unassigned service gives it to the booking's agent: the snapshot follows (same managed entity)
        if (booking.getServiceAgentId() == null && service.getAssignedAgentId() != null) {
            booking.setServiceAgentId(service.getAssignedAgentId());
            booking.setServiceAgentName(service.getAssignedAgentName());
            bookingRepository.save(booking);
        }
    }

    static final String VOYRA_FAIL_REASON = "Voyra could not complete this booking; nothing was charged";
    private static final java.util.Set<BookingDocumentType> VOYRA_VOUCHERS =
            java.util.EnumSet.of(BookingDocumentType.E_TICKET, BookingDocumentType.HOTEL_VOUCHER);

    private static void assertPlatform() {
        org.springframework.util.Assert.state(com.voyra.crm.security.SystemActor.isActive(),
                "Voyra bookings are written by the platform only");
    }

    private Booking lockVoyra(String bookingId) {
        assertPlatform();
        return bookingRepository.findByIdForUpdate(bookingId)
                .orElseThrow(() -> new com.voyra.crm.exception.NotFoundException("Booking not found: " + bookingId));
    }

    /**
     * The CRM mirror of a Voyra booking still being booked: PENDING, priced from {@code voucher} (cost plus a flat
     * markup), with no reference, no supplier bill and no word to the lead or its service until it is ticketed. Dated
     * {@code bookedAt}, when the platform booking was made, however much later the mirror is written.
     */
    @Transactional
    public String createVoyraPending(BookingCreateRequest request, BookingDocument voucher, String platformBookingId, java.time.Instant bookedAt) {
        assertPlatform();
        request.setPnr(null); // the reference comes with the ticket (confirmVoyraTicket)
        request.setHotelConfirmationNo(null);
        BigDecimal cost = nzMoney(voucher.getNetCost());
        BigDecimal price = com.voyra.crm.util.MarkupMath.sellingPrice(cost, MarkupMode.FLAT, voucher.getMarkupValue());
        request.setNetCost(cost);
        request.setSellingPrice(price);
        request.setMarkupMode(MarkupMode.FLAT);
        request.setMarkupValue(voucher.getMarkupValue());
        Booking booking = insertBooking(request, false);
        booking.setPlatformBookingId(platformBookingId);
        booking.setBookingDate(com.voyra.crm.util.FinancialYear.dateOf(bookedAt));
        booking.setCreatedDate(wallClock(bookedAt));
        bookingRepository.save(booking);
        voucher.setBookingId(booking.getId());
        voucher.setReferenceNumber(null);
        voucher.setMarkupMode(MarkupMode.FLAT);
        voucher.setSellingPrice(price);
        voucher.setVendorId(request.getVendorId());
        bookingDocumentRepository.save(voucher);
        return booking.getId();
    }

    /**
     * Voyra ticketed it: the booking takes its reference, its voucher is described and drafts its supplier bill, the
     * lead's service is marked booked and the booking is CONFIRMED (a fail-cancelled one is revived first). Any row
     * already past PENDING is left as it is (a later sync of a confirmed or really cancelled mirror). The bill is dated
     * {@code ticketedOn}, the day Voyra ticketed it.
     * @return the voucher's supplier bill id
     */
    @Transactional
    public String confirmVoyraTicket(String bookingId, String reference, String ticketNo, LocalDate ticketedOn,
                                     java.util.function.Consumer<BookingDocument> describe) {
        Booking booking = lockVoyra(bookingId);
        BookingDocument voucher = bookingDocumentRepository.findByBookingIdOrderBySortOrderAsc(bookingId).stream()
                .filter(d -> VOYRA_VOUCHERS.contains(d.getDocType())).findFirst()
                .orElseThrow(() -> new IllegalStateException("This Voyra booking has no ticket or voucher"));
        boolean revive = isFailCancelled(booking);
        if (booking.getBookingStatus() != BookingStatus.PENDING && !revive) {
            return voucher.getSupplierInvoiceId();
        }
        Map<String, String> before = AuditSnapshot.of(booking, AUDITED);
        setReference(booking, reference);
        booking.setTicketNo(ticketNo);
        voucher.setReferenceNumber(referenceOf(booking)); // as cut to the column by setReference
        describe.accept(voucher);
        voucher.setSupplierInvoiceId(draftVoucherBill(booking, voucher, voucher.getVendorId(), nzMoney(voucher.getNetCost()), ticketedOn));
        if (revive) {
            booking.setCancelReason(null);
            booking.setCancelledAt(null);
            booking.setCancelledBy(null);
            booking.setRefundState(RefundState.NOT_APPLICABLE);
        }
        booking.setBookingStatus(BookingStatus.CONFIRMED);
        touch(booking);
        bookingRepository.save(booking);
        bookingDocumentRepository.save(voucher);
        auditService.recordUpdate(AuditEntityType.BOOKING, booking.getId(), labelFor(booking),
                AuditSnapshot.diff(before, AuditSnapshot.of(booking, AUDITED)));
        if (booking.getServiceId() != null) {
            leadServiceRepository.findById(booking.getServiceId()).ifPresent(service -> announceLogged(booking, service));
        }
        if (revive && booking.getLeadId() != null) {
            leadTimelineService.record(booking.getLeadId(), booking.getServiceId(), LeadTimelineEventType.BOOKING_LOGGED,
                    "Voyra ticketed this booking after all");
        }
        return voucher.getSupplierInvoiceId();
    }

    /**
     * Voyra could not book it: CANCELLED at {@code failedAt} (when the platform booking failed) with the fixed reason and no
     * money; the lead's service was never booked, so it is left alone.
     */
    @Transactional
    public void failVoyraBooking(String bookingId, java.time.Instant failedAt) {
        Booking booking = lockVoyra(bookingId);
        if (booking.getBookingStatus() != BookingStatus.PENDING) {
            return; // already cancelled, or ticketed meanwhile (the ticket phase runs first)
        }
        Map<String, String> before = AuditSnapshot.of(booking, AUDITED);
        booking.setBookingStatus(BookingStatus.CANCELLED);
        booking.setCancelReason(VOYRA_FAIL_REASON);
        booking.setCancelledAt(wallClock(failedAt));
        booking.setCancelledBy(com.voyra.crm.security.SystemActor.USER_ID);
        booking.setRefundState(RefundState.NOT_APPLICABLE);
        touch(booking);
        bookingRepository.save(booking);
        auditService.recordUpdate(AuditEntityType.BOOKING, booking.getId(), labelFor(booking),
                AuditSnapshot.diff(before, AuditSnapshot.of(booking, AUDITED)));
        if (booking.getLeadId() != null) {
            leadTimelineService.record(booking.getLeadId(), booking.getServiceId(), LeadTimelineEventType.BOOKING_REMOVED,
                    labelOrType(booking) + " booking cancelled: " + VOYRA_FAIL_REASON);
        }
    }

    /**
     * The markup-only reprice of a Voyra booking (spec Part 3): its voucher's FLAT markup becomes {@code markupBase} and
     * the booking's price, markup and profit follow. The cost, the vendor and the supplier bill never change, so this does
     * not go through {@link #reverseVoucher} / {@link #applyVoucher}. Refused below what is already invoiced; the same
     * price again writes nothing.
     */
    @Transactional
    public void repriceVoyraMarkup(String bookingId, BigDecimal markupBase) {
        Booking booking = lockVoyra(bookingId);
        if (booking.getBookingStatus() != BookingStatus.CONFIRMED && booking.getBookingStatus() != BookingStatus.COMPLETED) {
            throw new com.voyra.crm.exception.BookingConflictException("MARKUP_NOT_APPLICABLE",
                    "Markup can be set only on a confirmed booking", Map.of());
        }
        List<BookingDocument> docs = bookingDocumentRepository.findByBookingIdOrderBySortOrderAsc(bookingId);
        BookingDocument voucher = docs.stream().filter(d -> VOYRA_VOUCHERS.contains(d.getDocType())).findFirst()
                .orElseThrow(() -> new IllegalStateException("This Voyra booking has no ticket or voucher"));
        BigDecimal price = com.voyra.crm.util.MarkupMath.sellingPrice(nzMoney(voucher.getNetCost()), MarkupMode.FLAT, markupBase);
        if (price.compareTo(nzMoney(voucher.getSellingPrice())) == 0) {
            return;
        }
        BigDecimal selling = docs.stream().filter(d -> d != voucher).map(d -> nzMoney(d.getSellingPrice())).reduce(price, BigDecimal::add);
        if (selling.compareTo(invoicedPrice(bookingId)) < 0) {
            throw new com.voyra.crm.exception.BookingConflictException("PRICE_BELOW_INVOICED",
                    "This price is below what you have invoiced; adjust the invoice first", Map.of());
        }
        Map<String, String> before = AuditSnapshot.of(booking, AUDITED);
        voucher.setMarkupMode(MarkupMode.FLAT);
        voucher.setMarkupValue(markupBase);
        voucher.setSellingPrice(price);
        booking.setMarkupMode(MarkupMode.FLAT);
        booking.setMarkupValue(markupBase);
        booking.setSellingPrice(selling);
        booking.setProfit(computeProfit(selling, booking.getNetCost(), booking.getCommission()));
        touch(booking);
        bookingRepository.save(booking);
        bookingDocumentRepository.save(voucher);
        auditService.recordUpdate(AuditEntityType.BOOKING, booking.getId(), labelFor(booking),
                AuditSnapshot.diff(before, AuditSnapshot.of(booking, AUDITED)));
        syncPaymentIfInvoiced(booking);
    }

    /** {@code instant} on the server's wall clock, as {@link LocalDateTime#now()} reads it for the booking's other timestamps. */
    static LocalDateTime wallClock(java.time.Instant instant) {
        return LocalDateTime.ofInstant(instant, java.time.ZoneId.systemDefault());
    }

    /** A Voyra booking the platform has not ticketed yet: no client money moves until it is confirmed. */
    static boolean waitingForVoyra(Booking b) {
        return b.getPlatformBookingId() != null && b.getBookingStatus() == BookingStatus.PENDING;
    }

    /** Cancelled by {@link #failVoyraBooking} (never by its reason text): the platform did it and no cancellation money was set. */
    static boolean isFailCancelled(Booking b) {
        return b.getBookingStatus() == BookingStatus.CANCELLED && b.getPlatformBookingId() != null
                && com.voyra.crm.security.SystemActor.USER_ID.equals(b.getCancelledBy()) && b.getCancellationType() == null;
    }

    /**
     * The "log a booking" path: the supplier has already confirmed (the caller holds a reference
     * and the voucher), so the booking is created CONFIRMED with its voucher document in the same
     * transaction. The money goes on the voucher, like any other: applying it sets the booking's
     * totals, checks the credit limit and drafts the supplier bill in the purchase currency. The
     * voucher file itself is stored by the caller before this runs - see {@link BookingLogService}.
     */
    @Transactional
    public BookingResponse logBooking(BookingCreateRequest request, String documentId, String fileKey,
                                      String fileName, String contentType, BookingDocumentType docType,
                                      String reference, com.voyra.crm.util.FxMath.Pricing pricing) {
        BigDecimal cost = request.getNetCost() != null ? request.getNetCost() : BigDecimal.ZERO;
        BigDecimal price = request.getSellingPrice() != null ? request.getSellingPrice() : BigDecimal.ZERO;
        com.voyra.crm.enums.MarkupMode mode = request.getMarkupMode();
        // A price typed without a markup mode is a flat markup over the cost.
        BigDecimal markup = mode != null ? request.getMarkupValue() : price.subtract(cost);
        request.setNetCost(BigDecimal.ZERO);
        request.setSellingPrice(BigDecimal.ZERO);
        request.setMarkupMode(null);
        request.setMarkupValue(null);
        Booking booking = bookingRepository.findById(createBooking(request).getId())
                .orElseThrow(() -> new IllegalStateException("Booking vanished mid-create"));
        BookingDocument voucher = BookingDocument.builder()
                .id(documentId)
                .bookingId(booking.getId())
                .docType(docType)
                .referenceNumber(reference)
                .fileKey(fileKey)
                .fileName(fileName)
                .contentType(contentType)
                .netCost(cost)
                .markupMode(mode != null ? mode : com.voyra.crm.enums.MarkupMode.FLAT)
                .markupValue(markup)
                .createdAt(LocalDateTime.now())
                .createdBy(SecurityContextUtil.getCurrentUserOrThrow().userId())
                .build();
        if (pricing != null) {
            voucher.keepForeign(pricing, baseCurrency.code());
        }
        applyVoucher(booking, voucher, request.getVendorId(), Boolean.TRUE.equals(request.getOverrideCreditLimit()));
        bookingDocumentRepository.save(voucher);
        booking.setBookingStatus(BookingStatus.CONFIRMED);
        bookingRepository.save(booking);
        return toResponse(booking);
    }

    @Transactional(readOnly = true)
    public List<BookingResponse> listBookings(BookingType typeFilter, BookingStatus statusFilter) {
        return listBookings(typeFilter, statusFilter, null, null, null);
    }

    /** FRD US-ACC-6.1's profitability filters - destination, agent, vendor. "Package Category" is
     *  covered by {@code typeFilter}; the booking has no separate category field. */
    @Transactional(readOnly = true)
    public List<BookingResponse> listBookings(BookingType typeFilter, BookingStatus statusFilter,
            String destinationFilter, String agentIdFilter, String vendorIdFilter) {
        return bookingRepository.findAll(
                        scopeSpecification(typeFilter, statusFilter, destinationFilter, agentIdFilter, vendorIdFilter, false))
                .stream().map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public PagedResponse<BookingResponse> listBookings(BookingType typeFilter, BookingStatus statusFilter, Pageable pageable) {
        return listBookings(typeFilter, statusFilter, null, null, null, pageable);
    }

    @Transactional(readOnly = true)
    public PagedResponse<BookingResponse> listBookings(BookingType typeFilter, BookingStatus statusFilter,
            String destinationFilter, String agentIdFilter, String vendorIdFilter, Pageable pageable) {
        return listBookings(typeFilter, statusFilter, destinationFilter, agentIdFilter, vendorIdFilter, null, null, pageable);
    }

    /** The Bookings screen: free-text search (booking no., client, destination, reference) over the caller's scope. */
    @Transactional(readOnly = true)
    public PagedResponse<BookingResponse> listBookings(BookingType typeFilter, BookingStatus statusFilter,
            String destinationFilter, String agentIdFilter, String vendorIdFilter, String query, String sort, Pageable pageable) {
        return listBookings(typeFilter, statusFilter, destinationFilter, agentIdFilter, vendorIdFilter, query, sort, false, pageable);
    }

    /** As above; {@code moneyPending} narrows to bookings with client money or a refund still open - the accountant's worklist. */
    @Transactional(readOnly = true)
    public PagedResponse<BookingResponse> listBookings(BookingType typeFilter, BookingStatus statusFilter,
            String destinationFilter, String agentIdFilter, String vendorIdFilter, String query, String sort,
            boolean moneyPending, Pageable pageable) {
        return listBookings(typeFilter, statusFilter, destinationFilter, agentIdFilter, vendorIdFilter, query, sort,
                moneyPending, com.voyra.crm.models.BookingListFilter.NONE, false, pageable);
    }

    /**
     * As above, plus the Bookings screen's column filters (dates, client, class, purchase currency, ...). With
     * {@code everyone} an agent gets every agent's bookings, the ones they may not change view only.
     */
    @Transactional(readOnly = true)
    public PagedResponse<BookingResponse> listBookings(BookingType typeFilter, BookingStatus statusFilter,
            String destinationFilter, String agentIdFilter, String vendorIdFilter, String query, String sort,
            boolean moneyPending, com.voyra.crm.models.BookingListFilter filter, boolean everyone, Pageable pageable) {
        org.springframework.data.domain.Sort order = com.voyra.crm.util.BookingSort.parse(sort);
        if (everyone && SecurityContextUtil.getCurrentUserOrThrow().isAgent()) {
            // the order, or which rows match, would give away what is left off the view-only rows
            if (order.getOrderFor("netCost") != null) {
                throw new IllegalArgumentException("Bookings of other agents can't be sorted by purchase price");
            }
            if (moneyPending || blankToNull(filter.purchaseCurrency()) != null) {
                throw new IllegalArgumentException("Bookings of other agents can't be filtered by purchase currency or pending money");
            }
        }
        pageable = org.springframework.data.domain.PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), order);
        Specification<Booking> spec = scopeSpecification(typeFilter, statusFilter, destinationFilter, agentIdFilter, vendorIdFilter, everyone)
                .and(BookingSpecifications.matches(filter, baseCurrency.code()));
        if (query != null && !query.isBlank()) {
            spec = spec.and(BookingSpecifications.searchMatches(query));
        }
        if (moneyPending) {
            spec = spec.and(BookingSpecifications.moneyPending());
        }
        Page<Booking> page = bookingRepository.findAll(spec, pageable);
        java.util.function.Predicate<Booking> viewOnly = viewOnly();
        return PagedResponse.from(page, b -> viewOnly.test(b) ? com.voyra.crm.util.BookingViewOnly.redact(toResponse(b)) : toResponse(b));
    }

    /**
     * FRD US-ACC-1.1's "Unbilled Bookings" workbench - CONFIRMED bookings with no live invoice,
     * computed server-side (see {@code BookingSpecifications#confirmedAndUnbilled}) rather than
     * the previous approach of loading every non-cancelled booking into the browser and deriving
     * state there. Same agent/owner/accountant scoping as {@link #listBookings}.
     */
    @Transactional(readOnly = true)
    public List<BookingResponse> listUnbilledBookings() {
        List<Specification<Booking>> predicates = new ArrayList<>();
        CustomUserPrincipal principal = SecurityContextUtil.getCurrentUserOrThrow();
        if (principal.isAgent()) {
            Agent agent = agentRepository.findById(principal.userId())
                    .orElseThrow(() -> new IllegalStateException("Agent not found: " + principal.userId()));
            predicates.add(BookingSpecifications.accessibleToAgent(principal.userId(), agent.getManageableServices()));
        }
        predicates.add(BookingSpecifications.confirmedAndUnbilled());
        return bookingRepository.findAll(Specification.allOf(predicates)).stream().map(this::toResponse).toList();
    }

    /** Owner/Accountant work queue - see {@link #raiseChangeAlerts}. Not agent-scoped: payables
     *  and accounting review surfaces are agency-wide, matching SupplierInvoiceController's gate. */
    @Transactional(readOnly = true)
    public List<AccountingChangeAlertResponse> listUnacknowledgedChangeAlerts() {
        Map<String, Booking> bookingsById = new java.util.HashMap<>();
        return accountingChangeAlertRepository.findByAcknowledgedFalseOrderByRaisedAtDesc().stream()
                .map(a -> {
                    Booking b = bookingsById.computeIfAbsent(a.getBookingId(),
                            bid -> bookingRepository.findById(bid).orElse(null));
                    return AccountingChangeAlertResponse.builder()
                            .id(a.getId()).bookingId(a.getBookingId())
                            .bookingLabel(b != null ? labelFor(b) : null)
                            .fieldName(a.getFieldName()).oldValue(a.getOldValue()).newValue(a.getNewValue())
                            .raisedAt(a.getRaisedAt()).raisedBy(a.getRaisedBy())
                            .acknowledged(a.getAcknowledged())
                            .acknowledgedAt(a.getAcknowledgedAt()).acknowledgedBy(a.getAcknowledgedBy())
                            .build();
                })
                .toList();
    }

    @Transactional
    public void acknowledgeChangeAlert(String id) {
        AccountingChangeAlert alert = accountingChangeAlertRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Change alert not found: " + id));
        alert.setAcknowledged(true);
        alert.setAcknowledgedAt(LocalDateTime.now());
        alert.setAcknowledgedBy(SecurityContextUtil.getCurrentUserOrThrow().userId());
        accountingChangeAlertRepository.save(alert);
    }

    /**
     * Built as a {@code Specification} rather than a chain of derived finders - see
     * {@code BookingSpecifications}'s javadoc. Exactly two queries total per call: one
     * {@code agentRepository.findById} to read {@code manageableServices} (agent callers only),
     * one {@code findAll(spec)} - independent of how many bookings exist.
     */
    private Specification<Booking> scopeSpecification(BookingType typeFilter, BookingStatus statusFilter,
            String destinationFilter, String agentIdFilter, String vendorIdFilter, boolean everyone) {
        CustomUserPrincipal principal = SecurityContextUtil.getCurrentUserOrThrow();
        List<Specification<Booking>> predicates = new ArrayList<>();
        if (principal.isAgent() && !everyone) {
            Agent agent = agentRepository.findById(principal.userId())
                    .orElseThrow(() -> new IllegalStateException("Agent not found: " + principal.userId()));
            predicates.add(BookingSpecifications.accessibleToAgent(principal.userId(), agent.getManageableServices()));
        }
        if (typeFilter != null) {
            predicates.add(BookingSpecifications.typeIs(typeFilter));
        }
        if (statusFilter != null) {
            predicates.add(BookingSpecifications.statusIs(statusFilter));
        }
        if (destinationFilter != null && !destinationFilter.isBlank()) {
            predicates.add(BookingSpecifications.destinationContains(destinationFilter));
        }
        if (agentIdFilter != null && !agentIdFilter.isBlank()) {
            predicates.add(BookingSpecifications.agentIs(agentIdFilter));
        }
        if (vendorIdFilter != null && !vendorIdFilter.isBlank()) {
            predicates.add(BookingSpecifications.vendorIs(vendorIdFilter));
        }
        return Specification.allOf(predicates);
    }

    @Transactional(readOnly = true)
    public BookingResponse getBooking(String id) {
        Booking booking = findReadableBooking(id);
        BookingResponse response = toResponse(booking);
        return viewOnly().test(booking) ? com.voyra.crm.util.BookingViewOnly.redact(response) : response;
    }

    /** Every booking on a lead, across every service - feeds LeadDetailResponse.bookings so the
     *  Services tab renders them with no extra round trip. Not access-checked here; the lead
     *  itself is already access-checked by the caller (LeadService.getLeadDetail). */
    @Transactional(readOnly = true)
    public List<BookingResponse> listForLead(String leadId) {
        return bookingRepository.findByLeadId(leadId).stream().map(this::toResponse).toList();
    }

    @Transactional
    public BookingResponse updateBooking(String id, BookingUpdateRequest request) {
        // Locked first: a supplier picked on a confirmed booking drafts its bill, once.
        bookingRepository.findByIdForUpdate(id);
        Booking booking = findWritableBooking(id);
        boolean alreadyConfirmed = booking.getBookingStatus() == BookingStatus.CONFIRMED;
        LocalDate oldDepartureDate = booking.getDepartureDate();
        Map<String, String> before = AuditSnapshot.of(booking, AUDITED);

        if (request.getPnr() != null) booking.setPnr(request.getPnr());
        if (request.getTicketNo() != null) booking.setTicketNo(request.getTicketNo());
        if (request.getAirline() != null) booking.setAirline(request.getAirline());
        if (request.getSupplier() != null) booking.setSupplier(request.getSupplier());
        if (request.getJourneyDate() != null) booking.setJourneyDate(request.getJourneyDate());
        if (request.getReturnDate() != null) booking.setReturnDate(request.getReturnDate());
        if (request.getTripType() != null) booking.setTripType(request.getTripType());
        if (request.getNotes() != null) booking.setNotes(request.getNotes().isBlank() ? null : request.getNotes());
        if (request.getFlightNumber() != null) booking.setFlightNumber(request.getFlightNumber());
        if (request.getFlightFrom() != null) booking.setFlightFrom(request.getFlightFrom());
        if (request.getFlightTo() != null) booking.setFlightTo(request.getFlightTo());
        if (request.getFlightCabin() != null) booking.setFlightCabin(request.getFlightCabin());
        if (request.getFlightDepartTime() != null) booking.setFlightDepartTime(request.getFlightDepartTime());
        if (request.getFlightArriveTime() != null) booking.setFlightArriveTime(request.getFlightArriveTime());
        if (request.getFlightArriveDate() != null) booking.setFlightArriveDate(request.getFlightArriveDate());
        if (request.getDestination() != null && !request.getDestination().isBlank()) booking.setDestination(request.getDestination());
        if (request.getVendorId() != null && !request.getVendorId().equals(booking.getVendorId())) {
            if (!bookingDocumentRepository.findByBookingIdOrderBySortOrderAsc(booking.getId()).isEmpty()) {
                throw new IllegalArgumentException("The supplier comes from this booking's vouchers - change it on its voucher");
            }
            setVendor(booking, request.getVendorId());
        }
        if (request.getHotelConfirmationNo() != null) booking.setHotelConfirmationNo(request.getHotelConfirmationNo());
        if (request.getHotelName() != null) booking.setHotelName(request.getHotelName());
        if (request.getHotelCity() != null) booking.setHotelCity(request.getHotelCity());
        if (request.getHotelCountryCode() != null) booking.setHotelCountryCode(request.getHotelCountryCode());
        if (request.getHotelCheckIn() != null) booking.setHotelCheckIn(request.getHotelCheckIn());
        if (request.getHotelCheckOut() != null) booking.setHotelCheckOut(request.getHotelCheckOut());
        if (request.getHotelRoomType() != null) booking.setHotelRoomType(request.getHotelRoomType());
        if (request.getHotelBoardBasis() != null) booking.setHotelBoardBasis(request.getHotelBoardBasis());
        if (request.getHotelRooms() != null) booking.setHotelRooms(request.getHotelRooms());
        if (request.getVisaApplicationNo() != null) booking.setVisaApplicationNo(request.getVisaApplicationNo());
        if (request.getVisaCountry() != null) booking.setVisaCountry(request.getVisaCountry());
        if (request.getVisaAppliedDate() != null) booking.setVisaAppliedDate(request.getVisaAppliedDate());
        if (request.getVisaAppointmentDate() != null) booking.setVisaAppointmentDate(request.getVisaAppointmentDate());
        if (request.getVisaIssuedDate() != null) booking.setVisaIssuedDate(request.getVisaIssuedDate());
        if (request.getTransferVoucherNo() != null) booking.setTransferVoucherNo(request.getTransferVoucherNo());
        if (request.getTransferVehicleType() != null) booking.setTransferVehicleType(request.getTransferVehicleType());
        if (request.getTransferPickup() != null) booking.setTransferPickup(request.getTransferPickup());
        if (request.getTransferDropoff() != null) booking.setTransferDropoff(request.getTransferDropoff());
        if (request.getTransferDate() != null) booking.setTransferDate(request.getTransferDate());
        if (request.getTransferTime() != null) booking.setTransferTime(request.getTransferTime());
        if (request.getMiscCategory() != null) booking.setMiscCategory(miscCategory(booking.getType(), request.getMiscCategory()));
        if (booking.getType() == BookingType.INSURANCE) {
            if (request.getInsuranceType() != null) booking.setInsuranceType(request.getInsuranceType());
            if (request.getInsuranceFromCountry() != null) booking.setInsuranceFromCountry(blankToNull(request.getInsuranceFromCountry()));
            if (request.getInsurancePersons() != null) booking.setInsurancePersons(request.getInsurancePersons());
        }
        // Cost and price come only from the vouchers (or Log Booking); a booking edit never sets them.
        if (request.getInternationalTrip() != null) booking.setInternationalTrip(request.getInternationalTrip());
        // Profit is never client-trusted - always recomputed server-side from the current values.
        booking.setProfit(computeProfit(booking.getSellingPrice(), booking.getNetCost(), booking.getCommission()));
        checkTrip(booking);
        booking.setDepartureDate(deriveDepartureDate(booking));

        List<AuditChange> changes = AuditSnapshot.diff(before, AuditSnapshot.of(booking, AUDITED));
        touch(booking);
        bookingRepository.save(booking);
        if (request.getPassengers() != null) {
            replacePassengers(booking.getId(), request.getPassengers());
        }
        if (alreadyConfirmed) {
            // A supplier picked only after confirming still owes their bill.
            draftSupplierBillOnce(booking);
        }
        // Same transaction as the save - a rollback loses the booking edit and its audit row together.
        auditService.recordUpdate(AuditEntityType.BOOKING, booking.getId(), labelFor(booking), changes);
        if (alreadyConfirmed) {
            raiseChangeAlerts(booking, changes);
        }
        reverseRecognitionIfRescheduledLater(booking, oldDepartureDate);
        log.info("Booking updated: bookingId={}, changedFields={}", id, changes.size());
        return toResponse(booking);
    }

    /**
     * ACCOUNTING_EXPANSION_ARCHITECTURE.md Rule 2.2.1 - type-agnostic, so the recognition job
     * never branches on booking type in SQL. Denormalisation by design, consistent with the
     * existing *_name snapshot columns.
     */
    private static void checkTrip(Booking booking) {
        TripRules.journey(booking.getType(), booking.getJourneyDate(), booking.getReturnDate());
        TripRules.stay(booking.getHotelCheckIn(), booking.getHotelCheckOut(), booking.getHotelRooms(), null);
        TripRules.transfer(booking.getTransferTime(), null);
    }

        private LocalDate deriveDepartureDate(Booking booking) {
        if (booking.getJourneyDate() != null) {
            return booking.getJourneyDate();
        }
        if (booking.getHotelCheckIn() != null) {
            return booking.getHotelCheckIn();
        }
        if (booking.getTransferDate() != null) {
            return booking.getTransferDate();
        }
        return null;
    }

    /**
     * Rule 2.5.1 - the only reschedule case needing code at the point of change. "Moved later,
     * not yet recognised" and any "moved earlier" case need nothing: the recognition job's live
     * query (Rule 2.4.1) already reads the current departure_date on every run. Only "moved
     * later while already recognised" must reverse here, because the job itself never sees a
     * date it didn't witness change. If no REVENUE_RECOGNIZED journal exists for any of this
     * booking's invoices, this is a no-op - the common case.
     */
    private void reverseRecognitionIfRescheduledLater(Booking booking, LocalDate oldDepartureDate) {
        LocalDate newDepartureDate = booking.getDepartureDate();
        if (newDepartureDate == null) {
            return;
        }
        if (oldDepartureDate != null && !newDepartureDate.isAfter(oldDepartureDate)) {
            return;
        }
        for (com.voyra.crm.entity.Invoice invoice : invoiceRepository.findByBookingId(booking.getId())) {
            journalEntryRepository.findBySourceTypeAndSourceIdAndPurpose(
                    com.voyra.crm.enums.JournalSourceType.INVOICE, invoice.getId(),
                    com.voyra.crm.enums.JournalPurpose.REVENUE_RECOGNIZED)
                    .ifPresent(entry -> journalService.reverse(entry.getId(),
                            "Booking " + booking.getId() + " departure rescheduled to " + newDepartureDate
                                    + ", after revenue was already recognized"));
        }
    }

    /**
     * FRD US-ACC-1.1's "any modification to itinerary line items after confirmation triggers a
     * change notification in the accounting workbench." Raised in the same transaction as the
     * audit-log write above, in addition to it - not in place of it. Gated on the booking already
     * being CONFIRMED at the START of this call (captured before any field was touched), which is
     * the cheapest check available: no extra query, since {@code bookingStatus} is already loaded.
     * A booking still PENDING raises nothing, matching today's behaviour exactly.
     */
    private void raiseChangeAlerts(Booking booking, List<AuditChange> changes) {
        if (changes.isEmpty()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        String actor = SecurityContextUtil.getCurrentUserOrThrow().userId();
        List<AccountingChangeAlert> alerts = changes.stream()
                .map(c -> AccountingChangeAlert.builder()
                        .id(UniqueIdResolver.resolve(accountingChangeAlertRepository::existsById))
                        .bookingId(booking.getId())
                        .fieldName(c.getField())
                        .oldValue(c.getOldValue())
                        .newValue(c.getNewValue())
                        .raisedAt(now)
                        .raisedBy(actor)
                        .acknowledged(false)
                        .build())
                .toList();
        accountingChangeAlertRepository.saveAll(alerts);
    }

    /**
     * FRD US-ACC-1.1: "the system verifies that the sum of supplier net costs plus agency markup
     * equals the total quoted client price before allowing financial record creation" - enforced
     * at the PENDING -&gt; CONFIRMED transition. Skipped entirely when the booking has no cost
     * components yet (the common case today - nothing to validate against), matching Decision 7,
     * Rule 7.4. A 0.01 tolerance absorbs rounding, not a real mismatch.
     */
    private void assertPriceIntegrity(Booking booking) {
        List<BookingCostComponent> components = bookingCostComponentRepository.findByBookingIdOrderBySortOrder(booking.getId());
        if (components.isEmpty()) {
            return;
        }
        BigDecimal componentTotal = components.stream()
                .map(BookingCostComponent::getNetCostInr)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal markup = computeMarkupAmount(booking, componentTotal);
        BigDecimal expectedSellingPrice = componentTotal.add(markup).setScale(2, java.math.RoundingMode.HALF_UP);
        BigDecimal actualSellingPrice = booking.getSellingPrice() != null ? booking.getSellingPrice() : BigDecimal.ZERO;
        BigDecimal variance = expectedSellingPrice.subtract(actualSellingPrice).abs();
        if (variance.compareTo(new BigDecimal("0.01")) > 0) {
            throw new IllegalStateException("Supplier net costs (" + componentTotal + ") plus markup (" + markup
                    + ") = " + expectedSellingPrice + ", but the quoted selling price is " + actualSellingPrice
                    + " - a variance of " + variance + ". Correct the booking's cost components, markup, or "
                    + "selling price before confirming.");
        }
    }

    private BigDecimal computeMarkupAmount(Booking booking, BigDecimal componentTotal) {
        BigDecimal markupValue = booking.getMarkupValue() != null ? booking.getMarkupValue() : BigDecimal.ZERO;
        if (booking.getMarkupMode() == MarkupMode.PERCENT) {
            return componentTotal.multiply(markupValue)
                    .divide(BigDecimal.valueOf(100), 2, java.math.RoundingMode.HALF_UP);
        }
        return markupValue;
    }

    @Transactional
    public BookingResponse updateStatus(String id, BookingStatusUpdateRequest request) {
        if (request.getBookingStatus() == BookingStatus.CANCELLED) {
            // Cancelling works out refunds and posts accounting - see BookingCancellationService.
            throw new IllegalArgumentException("Use POST /api/bookings/{id}/cancel to cancel a booking");
        }
        // Locked first: two confirms at once must not both draft the supplier bill.
        bookingRepository.findByIdForUpdate(id);
        Booking booking = findWritableBooking(id);
        if (booking.getBookingStatus() == BookingStatus.CANCELLED) {
            throw new IllegalStateException("A cancelled booking can't be reopened - create a new booking instead");
        }
        Map<String, String> before = AuditSnapshot.of(booking, AUDITED);
        boolean confirming = request.getBookingStatus() == BookingStatus.CONFIRMED
                && booking.getBookingStatus() == BookingStatus.PENDING;
        if (confirming) {
            assertReadyToConfirm(booking);
        }
        if (request.getBookingStatus() == BookingStatus.CONFIRMED && booking.getBookingStatus() != BookingStatus.CONFIRMED) {
            assertPriceIntegrity(booking);
        }
        booking.setBookingStatus(request.getBookingStatus());
        List<AuditChange> changes = AuditSnapshot.diff(before, AuditSnapshot.of(booking, AUDITED));
        touch(booking);
        bookingRepository.save(booking);
        auditService.recordUpdate(AuditEntityType.BOOKING, booking.getId(), labelFor(booking), changes);
        if (confirming) {
            draftSupplierBillOnce(booking);
        }
        log.info("Booking status updated: bookingId={}, status={}", id, request.getBookingStatus());
        return toResponse(booking);
    }

    /** The status half of a cancellation: audit, timeline and the lead service's status. The
     *  money half is BookingCancellationService's, which calls this inside its own transaction. */
    void markCancelled(Booking booking, String reason, LocalDateTime cancelledAt) {
        Map<String, String> before = AuditSnapshot.of(booking, AUDITED);
        booking.setBookingStatus(BookingStatus.CANCELLED);
        booking.setCancelReason(reason);
        booking.setCancelledAt(cancelledAt);
        booking.setCancelledBy(SecurityContextUtil.getCurrentUserOrThrow().userId());
        List<AuditChange> changes = AuditSnapshot.diff(before, AuditSnapshot.of(booking, AUDITED));
        touch(booking);
        bookingRepository.save(booking);
        auditService.recordUpdate(AuditEntityType.BOOKING, booking.getId(), labelFor(booking), changes);
        if (booking.getServiceId() != null) {
            leadTimelineService.record(booking.getLeadId(), booking.getServiceId(), LeadTimelineEventType.BOOKING_REMOVED,
                    labelOrType(booking) + " booking cancelled: " + reason);
            serviceBookingStatusSync.onBookingRemoved(booking.getServiceId());
        }
    }

    BookingResponse toResponsePublic(Booking booking) {
        return toResponse(booking);
    }

    @Transactional
    public BookingResponse updateDeadlines(String id, BookingDeadlineUpdateRequest request) {
        Booking booking = findWritableBooking(id);
        Map<String, String> before = AuditSnapshot.of(booking, AUDITED);
        if (request.getTicketingDeadline() != null) booking.setTicketingDeadline(request.getTicketingDeadline());
        if (request.getCancellationDeadline() != null) booking.setCancellationDeadline(request.getCancellationDeadline());
        if (request.getDeadlineNote() != null) booking.setDeadlineNote(request.getDeadlineNote());
        List<AuditChange> changes = AuditSnapshot.diff(before, AuditSnapshot.of(booking, AUDITED));
        touch(booking);
        bookingRepository.save(booking);
        auditService.recordUpdate(AuditEntityType.BOOKING, booking.getId(), labelFor(booking), changes);
        return toResponse(booking);
    }

    @Transactional
    public BookingResponse updatePaymentStatus(String id, BookingPaymentStatusUpdateRequest request) {
        Booking booking = findWritableBooking(id);
        if (booking.getPaymentStatusSource() == PaymentStatusSource.DERIVED) {
            throw new IllegalStateException("Payment status is derived from invoices - record a receipt instead");
        }
        Map<String, String> before = AuditSnapshot.of(booking, AUDITED);
        booking.setPaymentStatus(request.getPaymentStatus());
        List<AuditChange> changes = AuditSnapshot.diff(before, AuditSnapshot.of(booking, AUDITED));
        touch(booking);
        bookingRepository.save(booking);
        auditService.recordUpdate(AuditEntityType.BOOKING, booking.getId(), labelFor(booking), changes);
        return toResponse(booking);
    }

    /**
     * The one destructive verb on a booking. Refused once any accounting or feedback record
     * references it - those five tables are all keyed on booking.id, and none of them tolerate
     * a dangling reference the way {@code shift_handover.pinned_booking_ids} (a plain array,
     * no FK) silently does.
     *
     * <p>Every change runs in one transaction, so a failure part-way leaves nothing half-deleted.
     * The rows are soft-deleted and the stored voucher files are kept.
     */
    public void deleteBooking(String id) {
        transactionTemplate.execute(status -> {
            deleteBookingRows(id);
            return null;
        });
    }

    private void deleteBookingRows(String id) {
        Booking booking = findWritableBooking(id);
        if (booking.getBookingStatus() != BookingStatus.PENDING) {
            throw new IllegalStateException("Only a pending booking can be deleted - cancel it instead");
        }
        if (bookingHasAccountingRecords(id)) {
            throw new IllegalStateException("This booking has accounting records - cancel it instead");
        }

        // A bill nobody has approved yet carries no postings - it goes with the booking.
        for (com.voyra.crm.entity.SupplierInvoice bill : unpostedBills(id)) {
            supplierInvoiceService.cancelForBooking(bill.getId(), "Booking deleted");
        }

        bookingDocumentRepository.deleteByBookingId(id);
        deletePassengers(id);
        bookingRepository.delete(booking);
        auditService.recordUpdate(AuditEntityType.BOOKING, id, labelFor(booking), List.of());

        if (booking.getServiceId() != null) {
            leadTimelineService.record(booking.getLeadId(), booking.getServiceId(), LeadTimelineEventType.BOOKING_REMOVED,
                    labelOrType(booking) + " booking removed");
            serviceBookingStatusSync.onBookingRemoved(booking.getServiceId());
        }
        log.info("Booking deleted: bookingId={}", id);
    }

    private boolean bookingHasAccountingRecords(String bookingId) {
        return invoiceRepository.existsByBookingId(bookingId)
                || paymentReceiptRepository.existsByBookingId(bookingId)
                || creditNoteRepository.existsByBookingIdAndStatusNot(bookingId, CreditNoteStatus.CANCELLED)
                || customerLedgerEntryRepository.existsByBookingId(bookingId)
                || feedbackRepository.existsByBookingId(bookingId)
                || supplierPaymentRepository.existsByBookingId(bookingId)
                // An approved (or paid) supplier bill is posted to the ledger - deleting the booking would orphan it.
                || supplierInvoiceRepository.findByBookingIdAndStatusNot(bookingId, com.voyra.crm.enums.SupplierInvoiceStatus.CANCELLED)
                        .size() > unpostedBills(bookingId).size();
    }

    private List<com.voyra.crm.entity.SupplierInvoice> unpostedBills(String bookingId) {
        return supplierInvoiceRepository.findByBookingIdAndStatusNot(bookingId, com.voyra.crm.enums.SupplierInvoiceStatus.CANCELLED)
                .stream().filter(b -> b.getStatus() == com.voyra.crm.enums.SupplierInvoiceStatus.DRAFT
                        || b.getStatus() == com.voyra.crm.enums.SupplierInvoiceStatus.PENDING_APPROVAL)
                .toList();
    }

    /** Explicit, not a @PreUpdate - a JPA listener cannot reach the current principal (§5.3). */
    private void touch(Booking booking) {
        booking.setUpdatedAt(LocalDateTime.now());
        booking.setUpdatedBy(SecurityContextUtil.getCurrentUserOrThrow().userId());
    }

    /** BK-00042: five digits so numbers line up in lists, growing naturally past 99,999. */
    public static String bookingRef(Long bookingNumber) {
        return bookingNumber == null ? null : String.format("BK%08d", bookingNumber);
    }

    /** A voucher's fields its booking's History follows, and how History names them (client 2026-12-02). */
    static final Map<String, String> VOUCHER_AUDITED = new java.util.LinkedHashMap<>();
    static {
        VOUCHER_AUDITED.put("docType", "type");
        VOUCHER_AUDITED.put("referenceNumber", "reference");
        VOUCHER_AUDITED.put("issuedDate", "issued date");
        VOUCHER_AUDITED.put("vendorId", "supplier");
        VOUCHER_AUDITED.put("netCost", "purchase price");
        VOUCHER_AUDITED.put("sellingPrice", "selling price");
        VOUCHER_AUDITED.put("markupMode", "markup type");
        VOUCHER_AUDITED.put("markupValue", "markup");
        VOUCHER_AUDITED.put("purchaseCurrency", "purchase currency");
        VOUCHER_AUDITED.put("purchasePrice", "purchase price in its currency");
        VOUCHER_AUDITED.put("paymentMode", "paid to supplier by");
        VOUCHER_AUDITED.put("paymentBank", "bank");
        VOUCHER_AUDITED.put("paymentRef", "UTR / reference");
        VOUCHER_AUDITED.put("notes", "notes");
    }

    /** Blank and unset read the same, so a form that sends "" for an empty note records no change. */
    static Map<String, String> voucherSnapshot(BookingDocument d) {
        Map<String, String> snapshot = AuditSnapshot.of(d, VOUCHER_AUDITED.keySet().toArray(String[]::new));
        snapshot.replaceAll((k, v) -> v == null || v.isBlank() ? null : v);
        return snapshot;
    }

    /** What a voucher's edit changed, each named "Voucher ABC123: purchase price" so History reads it as is. */
    static List<AuditChange> voucherChanges(BookingDocument d, Map<String, String> before) {
        String name = "Voucher " + (d.getReferenceNumber() == null || d.getReferenceNumber().isBlank() ? words(d.getDocType().name()) : d.getReferenceNumber().trim());
        return AuditSnapshot.diff(before, voucherSnapshot(d)).stream()
                .map(c -> AuditChange.builder().field(name + ": " + VOUCHER_AUDITED.get(c.getField())).oldValue(c.getOldValue()).newValue(c.getNewValue()).build())
                .toList();
    }

    /** One line naming a voucher and its money, for its add and removal in History. */
    static String voucherSummary(BookingDocument d) {
        return words(d.getDocType().name())
                + (d.getReferenceNumber() == null || d.getReferenceNumber().isBlank() ? "" : " " + d.getReferenceNumber().trim())
                + ", purchase " + amount(d.getNetCost()) + ", selling " + amount(d.getSellingPrice())
                + (d.getPaymentMode() == null ? "" : ", paid by " + (d.getPaymentMode() == com.voyra.crm.enums.PaymentMode.UPI ? "UPI" : words(d.getPaymentMode().name())))
                + (d.getPaymentBank() == null ? "" : " " + d.getPaymentBank())
                + (d.getPaymentRef() == null ? "" : " " + d.getPaymentRef());
    }

    private static String amount(java.math.BigDecimal v) {
        return v.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString(); // a voucher's cost and price are never null (builder default 0)
    }

    private static String words(String constant) {
        String w = constant.replace('_', ' ').toLowerCase();
        return Character.toUpperCase(w.charAt(0)) + w.substring(1);
    }

    /** Records a voucher's add, edit or removal on its booking's History; nothing when nothing changed. */
    void auditVoucher(Booking booking, List<AuditChange> changes) {
        if (!changes.isEmpty()) auditService.recordUpdate(AuditEntityType.BOOKING, booking.getId(), labelFor(booking), changes);
    }

    private String labelFor(Booking b) {
        String ref = bookingRef(b.getBookingNumber());
        return (ref != null ? ref + " · " : "") + b.getClientName() + " / " + b.getDestination();
    }

    private String labelOrType(Booking b) {
        String type = b.getType().name();
        return b.getSupplier() != null ? b.getSupplier() : type.charAt(0) + type.substring(1).toLowerCase();
    }

    /** The free-text supplier as given, else the picked Vendor's name, so the booking always shows who it is with; a blank one is none. */
    private String supplierName(String supplier, String vendorId) {
        if (supplier != null && !supplier.isBlank()) return supplier;
        if (vendorId == null || vendorId.isBlank()) return null;
        return vendorRepository.findById(vendorId).map(Vendor::getName).orElse(null);
    }

    /**
     * A voucher is how a booking gets booked and priced: its cost, and the selling price worked out
     * from its markup, add to the booking's totals; its reference becomes the booking's when it has
     * none; a voucher with a supplier and a cost drafts its own supplier bill; and the voucher that
     * makes a pending booking ready (reference + price) confirms it. Called inside the document's
     * own transaction, after the row lock.
     */
    void applyVoucher(Booking booking, BookingDocument voucher, String requestedVendorId, boolean overrideCreditLimit) {
        BigDecimal cost = voucher.getNetCost() != null ? voucher.getNetCost() : BigDecimal.ZERO;
        voucher.setSellingPrice(voucher.getMarkupMode() == null ? BigDecimal.ZERO
                : com.voyra.crm.util.MarkupMath.sellingPrice(cost, voucher.getMarkupMode(), voucher.getMarkupValue()));
        clientCreditService.assertWithinLimit(booking.getClientId(), voucher.getSellingPrice(), overrideCreditLimit);
        // a Voyra booking's extra is bought outside Voyra: from its own supplier, never "Voyra Platform"
        boolean voyraExtra = booking.getPlatformBookingId() != null;
        String vendorId = requestedVendorId != null && !requestedVendorId.isBlank() ? requestedVendorId
                : voyraExtra ? null : booking.getVendorId();
        if (blank(vendorId)) {
            throw new IllegalArgumentException("Pick the supplier of this voucher");
        }
        if (voyraExtra && vendorId.equals(booking.getVendorId())) {
            throw new IllegalArgumentException("Voyra supplies only what you book with Voyra - pick who sold you this");
        }
        // One supplier per booking: beside other vouchers a voucher is with the booking's supplier.
        List<BookingDocument> otherVouchers = bookingDocumentRepository.findByBookingIdOrderBySortOrderAsc(booking.getId()).stream()
                .filter(d -> !java.util.Objects.equals(d.getId(), voucher.getId())).toList();
        boolean others = !otherVouchers.isEmpty();
        if (others && !voyraExtra && !blank(booking.getVendorId()) && !booking.getVendorId().equals(vendorId)) {
            throw new IllegalArgumentException("This booking is with " + booking.getSupplier()
                    + " - every voucher on a booking is with its one supplier");
        }
        voucher.setVendorId(vendorId);
        if (nzMoney(voucher.getCommission()).signum() > 0 && booking.getType() != BookingType.FLIGHT) {
            throw new IllegalArgumentException("Commission is taken on flight tickets only");
        }

        Map<String, String> before = AuditSnapshot.of(booking, AUDITED);
        boolean wasConfirmed = booking.getBookingStatus() == BookingStatus.CONFIRMED;
        // The booking's supplier is its first voucher's (invoices are combined by supplier).
        if (!others && !vendorId.equals(booking.getVendorId())) {
            setVendor(booking, vendorId);
        }
        // A voucher-priced booking is the sum of its live vouchers: a price typed on create (API only) is replaced, never added to.
        booking.setNetCost(otherVouchers.stream().map(d -> nzMoney(d.getNetCost())).reduce(cost, BigDecimal::add));
        booking.setSellingPrice(otherVouchers.stream().map(d -> nzMoney(d.getSellingPrice())).reduce(voucher.getSellingPrice(), BigDecimal::add));
        booking.setCommission(otherVouchers.stream().map(d -> nzMoney(d.getCommissionInr())).reduce(nzMoney(voucher.getCommissionInr()), BigDecimal::add));
        booking.setProfit(computeProfit(booking.getSellingPrice(), booking.getNetCost(), booking.getCommission()));
        if (voucher.getMarkupMode() != null && !voyraExtra) { // a Voyra booking's markup stays Voyra's
            booking.setMarkupMode(voucher.getMarkupMode());
            booking.setMarkupValue(voucher.getMarkupValue());
        }
        if (blank(referenceOf(booking)) && !blank(voucher.getReferenceNumber())) {
            setReference(booking, voucher.getReferenceNumber().trim());
        }
        if (booking.getBookingStatus() == BookingStatus.PENDING && readyToConfirm(booking)) {
            booking.setBookingStatus(BookingStatus.CONFIRMED);
        }
        if (cost.signum() > 0) {
            voucher.setSupplierInvoiceId(draftVoucherBill(booking, voucher, vendorId, cost, LocalDate.now()));
        }
        List<AuditChange> changes = AuditSnapshot.diff(before, AuditSnapshot.of(booking, AUDITED));
        touch(booking);
        bookingRepository.save(booking);
        auditService.recordUpdate(AuditEntityType.BOOKING, booking.getId(), labelFor(booking), changes);
        if (wasConfirmed) {
            raiseChangeAlerts(booking, changes);
        }
        syncPaymentIfInvoiced(booking);
    }

    /** The bill is in what the supplier charged: the voucher's purchase currency at its rate, else base. @return its id */
    private String draftVoucherBill(Booking booking, BookingDocument voucher, String vendorId, BigDecimal cost, LocalDate billDate) {
        return supplierInvoiceService.draftForVoucher(booking, vendorId, voucher.getReferenceNumber(),
                voucher.getPurchaseCurrency(), voucher.getPurchaseCurrency() != null ? voucher.getPurchasePrice() : cost,
                voucher.getPurchaseRate(), voucher.getCommission(), voucher.getSupplierTds(), billDate).getId();
    }

    /** Once invoiced, a voucher added or taken off changes what is still to collect - and so the payment status. */
    private void syncPaymentIfInvoiced(Booking booking) {
        if (booking.getPaymentStatusSource() == PaymentStatusSource.DERIVED) {
            bookingAccountingSync.syncPayment(booking.getId());
        }
    }

    /**
     * Takes a voucher's amounts back off the booking and withdraws its still-unposted supplier bill.
     * Refused once that bill is approved, or when the booking would end up priced below what is
     * already invoiced.
     */
    void reverseVoucher(Booking booking, BookingDocument voucher) {
        reverseVoucher(booking, voucher, true);
    }

    /** @param guardInvoiced false while editing a voucher - the caller checks the price after the new amounts are in */
    void reverseVoucher(Booking booking, BookingDocument voucher, boolean guardInvoiced) {
        BigDecimal cost = voucher.getNetCost() != null ? voucher.getNetCost() : BigDecimal.ZERO;
        BigDecimal price = voucher.getSellingPrice() != null ? voucher.getSellingPrice() : BigDecimal.ZERO;
        if (cost.signum() == 0 && price.signum() == 0) {
            return;
        }
        if (voucher.getSupplierInvoiceId() != null) {
            com.voyra.crm.entity.SupplierInvoice bill = supplierInvoiceRepository.findById(voucher.getSupplierInvoiceId()).orElse(null);
            if (bill != null && bill.getStatus() != com.voyra.crm.enums.SupplierInvoiceStatus.CANCELLED) {
                if (bill.getStatus() != com.voyra.crm.enums.SupplierInvoiceStatus.DRAFT
                        && bill.getStatus() != com.voyra.crm.enums.SupplierInvoiceStatus.PENDING_APPROVAL) {
                    throw new IllegalStateException("This voucher's supplier bill is already approved - "
                            + (guardInvoiced ? "it can't be removed" : "its cost, markup or supplier can't be changed"));
                }
                supplierInvoiceService.cancelForBooking(bill.getId(), "Voucher removed");
            }
        }
        BigDecimal newPrice = booking.getSellingPrice().subtract(price);
        if (guardInvoiced && newPrice.compareTo(invoicedPrice(booking.getId())) < 0) {
            throw new IllegalStateException("This voucher's price is already invoiced - it can't be removed");
        }
        Map<String, String> before = AuditSnapshot.of(booking, AUDITED);
        booking.setNetCost(booking.getNetCost().subtract(cost).max(BigDecimal.ZERO));
        booking.setSellingPrice(newPrice.max(BigDecimal.ZERO));
        booking.setCommission(nzMoney(booking.getCommission()).subtract(nzMoney(voucher.getCommissionInr())).max(BigDecimal.ZERO));
        booking.setProfit(computeProfit(booking.getSellingPrice(), booking.getNetCost(), booking.getCommission()));
        // Removing the last priced voucher un-books it: a booking is never "Confirmed" at ₹0.
        // (An edit re-applies the voucher straight after, so only a removal does this.)
        boolean unconfirmed = guardInvoiced && booking.getBookingStatus() == BookingStatus.CONFIRMED
                && booking.getSellingPrice().signum() == 0;
        if (unconfirmed) {
            booking.setBookingStatus(BookingStatus.PENDING);
        }
        List<AuditChange> changes = AuditSnapshot.diff(before, AuditSnapshot.of(booking, AUDITED));
        touch(booking);
        bookingRepository.save(booking);
        auditService.recordUpdate(AuditEntityType.BOOKING, booking.getId(), labelFor(booking), changes);
        if (booking.getBookingStatus() == BookingStatus.CONFIRMED) {
            raiseChangeAlerts(booking, changes);
        }
        syncPaymentIfInvoiced(booking);
    }

    /** What a Voyra booking takes on top of Voyra's own ticket or hotel voucher, once it is confirmed (2026-11-25). */
    static final java.util.Set<BookingDocumentType> EXTRAS_ON_VOYRA =
            java.util.EnumSet.of(BookingDocumentType.ANCILLARY, BookingDocumentType.INSURANCE, BookingDocumentType.OTHER);

    /**
     * The booking for a voucher write: row lock first, then the usual access check (two vouchers saved at once must
     * not lose either's amounts); the caller checks the write with {@link #checkVoucherWrite}.
     */
    Booking lockForVoucher(String id) {
        bookingRepository.findByIdForUpdate(id);
        return findAccessibleBooking(id);
    }

    /**
     * Any booking takes vouchers; a Voyra booking only extra ones ({@link #EXTRAS_ON_VOYRA}: every one of
     * {@code types}, the voucher's type before and after an edit) and only once Voyra confirmed it. Voyra's own
     * voucher, and a cancelled Voyra booking, stay the platform's (409 MANAGED_FROM_PLATFORM).
     */
    static void checkVoucherWrite(Booking booking, BookingDocumentType... types) {
        if (booking.getPlatformBookingId() == null || com.voyra.crm.security.SystemActor.isActive()) {
            return;
        }
        com.voyra.crm.util.PlatformManaged.check(booking.getBookingStatus() == BookingStatus.CANCELLED
                || java.util.Arrays.stream(types).anyMatch(t -> !EXTRAS_ON_VOYRA.contains(t)));
        if (booking.getBookingStatus() == BookingStatus.PENDING) {
            throw new com.voyra.crm.exception.BookingConflictException("WAITING_FOR_VOYRA",
                    "Voyra is still booking this; add extras once it is confirmed", Map.of());
        }
    }

    /** {@link #findAccessibleBooking} for a change: a platform booking's CRM mirror is changed only by the platform (409). */
    Booking findWritableBooking(String id) {
        Booking booking = findAccessibleBooking(id);
        com.voyra.crm.util.PlatformManaged.check(booking.getPlatformBookingId() != null);
        return booking;
    }

    /** Removes a voucher and its amounts in one transaction. @return its stored file key, deleted by the caller after commit */
    @Transactional
    public String removeVoucher(String bookingId, String documentId) {
        Booking booking = lockForVoucher(bookingId);
        BookingDocument document = bookingDocumentRepository.findByIdAndBookingId(documentId, bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Document not found: " + documentId));
        checkVoucherWrite(booking, document.getDocType());
        assertNotInvoiced(document);
        reverseVoucher(booking, document);
        auditVoucher(booking, List.of(AuditChange.builder().field("Voucher removed").oldValue(voucherSummary(document)).build()));
        bookingDocumentRepository.delete(document);
        syncReference(booking, document.getReferenceNumber());
        return document.getFileKey();
    }

    /** What of the booking its issued invoices bill: the price, and which vouchers. */
    InvoiceLineSource.Invoiced invoiced(String bookingId) {
        return invoiceLineSource.invoiced(bookingId);
    }

    /** An invoiced voucher is a record; one on a live draft waits for that draft. Neither may change. */
    void assertNotInvoiced(BookingDocument document) {
        if (invoiced(document.getBookingId()).covers(document)) {
            throw new IllegalStateException("This voucher is already invoiced - it can't be changed or removed");
        }
        if (invoiceLineSource.draftVoucherIds(document.getBookingId()).contains(document.getId())) {
            throw new IllegalStateException("This voucher is on a draft invoice - delete that draft first to change or remove it");
        }
    }

    /** The selling price already on the booking's live tax invoices, before GST. */
    public BigDecimal invoicedPrice(String bookingId) {
        return invoiced(bookingId).price();
    }

    /** Vouchers a live draft invoice bills. */
    java.util.Set<String> draftVoucherIds(String bookingId) {
        return invoiceLineSource.draftVoucherIds(bookingId);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String referenceOf(Booking b) {
        return switch (b.getType()) {
            case HOTEL -> b.getHotelConfirmationNo();
            case VISA -> b.getVisaApplicationNo();
            case TRANSFER -> b.getTransferVoucherNo();
            default -> b.getPnr();
        };
    }

    private static void setReference(Booking b, String reference) {
        if (reference != null && reference.length() > 100) reference = reference.substring(0, 100);
        switch (b.getType()) {
            case HOTEL -> b.setHotelConfirmationNo(reference);
            case VISA -> b.setVisaApplicationNo(reference);
            case TRANSFER -> b.setTransferVoucherNo(reference);
            default -> b.setPnr(reference);
        }
    }

    /**
     * The booking's reference follows its live vouchers, re-derived after every voucher add, edit
     * or removal: the priced vouchers' references, else any voucher's. With no voucher reference
     * left, a reference that only {@code staleReference} (the removed or edited voucher's old one)
     * gave is cleared; one typed on the booking itself is kept.
     */
    void syncReference(Booking booking, String staleReference) {
        List<BookingDocument> live = bookingDocumentRepository.findByBookingIdOrderBySortOrderAsc(booking.getId()).stream()
                .filter(d -> !blank(d.getReferenceNumber()))
                .sorted(java.util.Comparator.comparing(BookingDocument::getCreatedAt,
                        java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())))
                .toList();
        List<BookingDocument> priced = live.stream()
                .filter(d -> d.getSellingPrice() != null && d.getSellingPrice().signum() > 0).toList();
        List<String> refs = (priced.isEmpty() ? live : priced).stream()
                .map(d -> d.getReferenceNumber().trim()).distinct().toList();
        String current = referenceOf(booking);
        String next;
        if (!refs.isEmpty()) {
            next = joinReferences(refs);
        } else if (!blank(staleReference) && !blank(current) && current.contains(staleReference.trim())) {
            next = null;
        } else {
            next = current;
        }
        if (java.util.Objects.equals(current, next)
                && !(booking.getBookingStatus() == BookingStatus.PENDING && readyToConfirm(booking))) return;
        Map<String, String> before = AuditSnapshot.of(booking, AUDITED);
        setReference(booking, next);
        // A priced voucher that only now gets its reference makes the booking ready, as in applyVoucher.
        if (booking.getBookingStatus() == BookingStatus.PENDING && readyToConfirm(booking)) {
            booking.setBookingStatus(BookingStatus.CONFIRMED);
        }
        touch(booking);
        bookingRepository.save(booking);
        auditService.recordUpdate(AuditEntityType.BOOKING, booking.getId(), labelFor(booking),
                AuditSnapshot.diff(before, AuditSnapshot.of(booking, AUDITED)));
    }

    /** "A, B, C" within the 100-character reference column; past that "A, B +3 more" - every PNR is still searchable on its voucher. */
    static String joinReferences(List<String> refs) {
        String all = String.join(", ", refs);
        if (all.length() <= 100) return all;
        StringBuilder shown = new StringBuilder();
        int n = 0;
        while (true) { // ends by break: with every ref the candidate is the whole join, over 100
            String ref = refs.get(n);
            String more = " +" + (refs.size() - n - 1) + " more";
            String candidate = (n == 0 ? "" : shown + ", ") + ref;
            if (candidate.length() + more.length() > 100) break;
            shown.setLength(0);
            shown.append(candidate);
            n++;
        }
        return (n == 0 ? refs.get(0).substring(0, Math.min(refs.get(0).length(), 90)) : shown.toString())
                + " +" + (refs.size() - Math.max(n, 1)) + " more";
    }

    private static boolean readyToConfirm(Booking b) {
        return !blank(referenceOf(b)) && b.getSellingPrice() != null && b.getSellingPrice().signum() > 0;
    }

    /** A booking is confirmed once it is really booked: the supplier's reference and the price are on it. */
    static void assertReadyToConfirm(Booking b) {
        if (!readyToConfirm(b)) {
            throw new IllegalArgumentException("Add the booking reference and selling price before confirming");
        }
    }

    /**
     * Confirmed with the supplier = their bill is due. A booking with a real Vendor (not just a
     * free-text supplier name) and a cost drafts its supplier bill for Accounts > Supplier Bills,
     * from the cost as it stands at confirmation - a pending booking's fare is still moving. Once:
     * a booking that already has a live bill keeps that one.
     */
    private void draftSupplierBillOnce(Booking booking) {
        if (booking.getVendorId() != null && !booking.getVendorId().isBlank()
                && booking.getNetCost() != null && booking.getNetCost().compareTo(BigDecimal.ZERO) > 0
                && supplierInvoiceRepository.findByBookingIdAndStatusNot(booking.getId(),
                        com.voyra.crm.enums.SupplierInvoiceStatus.CANCELLED).isEmpty()) {
            supplierInvoiceService.createAutoDraft(booking, booking.getVendorId());
        }
    }

    /** Points the booking at a Vendor. Refused once a supplier bill is on the booking - that bill is
     *  the other vendor's, so it has to be cancelled first in Accounts. */
    private void setVendor(Booking booking, String vendorId) {
        if (vendorId.isBlank()) return;
        Vendor vendor = vendorRepository.findById(vendorId)
                .orElseThrow(() -> new IllegalArgumentException("Supplier not found: " + vendorId));
        // Only the default for new vouchers: each voucher keeps its own supplier and bill.
        booking.setVendorId(vendor.getId());
        booking.setSupplier(vendor.getName());
    }

    /** Selling price less cost, plus the commission the suppliers pay the agency. */
    private BigDecimal computeProfit(BigDecimal sellingPrice, BigDecimal netCost, BigDecimal commission) {
        BigDecimal selling = sellingPrice != null ? sellingPrice : BigDecimal.ZERO;
        BigDecimal cost = netCost != null ? netCost : BigDecimal.ZERO;
        return selling.subtract(cost).add(commission != null ? commission : BigDecimal.ZERO);
    }

    /**
     * Sets a voucher's commission from what was typed, after its purchase figures are set: % of its Basic charge or a
     * flat amount, both in the purchase currency, with the supplier's TDS on it; and the commission in base.
     */
    static void applyCommission(BookingDocument d, com.voyra.crm.enums.MarkupMode mode, BigDecimal value, BigDecimal tdsRate) {
        BigDecimal gross = d.getPurchasePrice() != null ? d.getPurchasePrice() : d.getNetCost();
        com.voyra.crm.util.VoucherCharges.Commission c = com.voyra.crm.util.VoucherCharges.commission(d.getCharges(), gross, mode, value, tdsRate);
        d.setCommissionMode(c.mode());
        d.setCommissionValue(c.value());
        d.setSupplierTdsRate(c.tdsRate());
        d.setCommission(c.amount());
        d.setSupplierTds(c.tds());
        d.setCommissionInr(c.amount().multiply(d.getPurchaseRate() != null ? d.getPurchaseRate() : BigDecimal.ONE)
                .setScale(2, java.math.RoundingMode.HALF_UP));
    }

    /**
     * The accountant set a voucher's commission ({@code priced} holds the new figures): the booking's profit and the
     * voucher's supplier bill, which must not be approved yet, follow it.
     */
    /**
     * A voucher re-priced at a flat markup over its cost (set on a draft invoice, client request 2026-12-30): only the
     * selling side moves - the booking's price and profit; its cost, supplier bill and the bill's approval stay.
     */
    void changeMarkup(Booking booking, BookingDocument voucher, BigDecimal markup) {
        if (booking.getBookingStatus() == BookingStatus.CANCELLED) {
            throw new IllegalStateException("This booking is cancelled - its price can't change");
        }
        BigDecimal price = nzMoney(voucher.getNetCost()).add(markup).setScale(2, java.math.RoundingMode.HALF_UP);
        BigDecimal delta = price.subtract(nzMoney(voucher.getSellingPrice()));
        clientCreditService.assertWithinLimit(booking.getClientId(), delta, false);
        Map<String, String> before = AuditSnapshot.of(booking, AUDITED);
        voucher.setMarkupMode(MarkupMode.FLAT);
        voucher.setMarkupValue(markup);
        voucher.setMarkupCurrency(null);
        voucher.setMarkupInput(null);
        voucher.setMarkupRate(null);
        voucher.setSellingPrice(price);
        booking.setSellingPrice(booking.getSellingPrice().add(delta));
        if (booking.getSellingPrice().compareTo(invoicedPrice(booking.getId())) < 0) {
            throw new IllegalStateException("This booking's price is already invoiced - it can't go below that");
        }
        booking.setProfit(computeProfit(booking.getSellingPrice(), booking.getNetCost(), booking.getCommission()));
        if (booking.getPlatformBookingId() == null) { // a Voyra booking's markup stays Voyra's
            booking.setMarkupMode(MarkupMode.FLAT);
            booking.setMarkupValue(markup);
        }
        List<AuditChange> changes = AuditSnapshot.diff(before, AuditSnapshot.of(booking, AUDITED));
        touch(booking);
        bookingRepository.save(booking);
        auditService.recordUpdate(AuditEntityType.BOOKING, booking.getId(), labelFor(booking), changes);
        if (booking.getBookingStatus() == BookingStatus.CONFIRMED) {
            raiseChangeAlerts(booking, changes);
        }
        syncPaymentIfInvoiced(booking);
    }

    void changeCommission(Booking booking, BookingDocument voucher, BookingDocument priced) {
        if (nzMoney(priced.getCommission()).compareTo(nzMoney(voucher.getCommission())) == 0
                && nzMoney(priced.getSupplierTds()).compareTo(nzMoney(voucher.getSupplierTds())) == 0) {
            return;
        }
        if (booking.getBookingStatus() == BookingStatus.CANCELLED) {
            throw new IllegalStateException("This booking is cancelled - its commission can't change");
        }
        if (nzMoney(priced.getCommission()).signum() > 0) {
            if (booking.getType() != BookingType.FLIGHT) {
                throw new IllegalArgumentException("Commission is taken on flight tickets only");
            }
            if (voucher.getSupplierInvoiceId() == null) {
                throw new IllegalArgumentException("This voucher has no supplier bill - it needs a supplier and a cost first");
            }
        }
        if (voucher.getSupplierInvoiceId() != null) {
            supplierInvoiceService.setDraftCommission(voucher.getSupplierInvoiceId(), priced.getCommission(), priced.getSupplierTds());
        }
        Map<String, String> before = AuditSnapshot.of(booking, AUDITED);
        booking.setCommission(nzMoney(booking.getCommission()).subtract(nzMoney(voucher.getCommissionInr()))
                .add(nzMoney(priced.getCommissionInr())).max(BigDecimal.ZERO));
        booking.setProfit(computeProfit(booking.getSellingPrice(), booking.getNetCost(), booking.getCommission()));
        touch(booking);
        bookingRepository.save(booking);
        auditService.recordUpdate(AuditEntityType.BOOKING, booking.getId(), labelFor(booking),
                AuditSnapshot.diff(before, AuditSnapshot.of(booking, AUDITED)));
    }

    /** A standalone booking is gated by its own type, as a service-linked one is by its service: the agent
     *  creating it must handle that type (an owner handles every type). PACKAGE has no service type. */
    private void assertAgentHandlesStandaloneType(BookingType type, String agentId) {
        ServiceType serviceType = type != null ? ServiceBookingTypeMapper.forBooking(type) : null;
        if (serviceType == null) {
            return;
        }
        List<ServiceType> handled = agentRepository.findById(agentId).map(Agent::getManageableServices).orElse(null);
        if (handled == null || !handled.contains(serviceType)) {
            throw new AccessDeniedException("You don't handle " + serviceType + " - only agents who do can create a " + serviceType + " booking");
        }
    }

    private AuthorResolver.AuthorInfo resolveOwningAgent(String requestedAgentId) {
        CustomUserPrincipal principal = SecurityContextUtil.getCurrentUserOrThrow();
        if (principal.isAgent()) {
            Agent agent = agentRepository.findById(principal.userId())
                    .orElseThrow(() -> new IllegalStateException("Agent not found: " + principal.userId()));
            return new AuthorResolver.AuthorInfo(agent.getId(), agent.getName());
        }
        // Owner: the booking is theirs and any requested agent is ignored; the platform mirror names who issued it.
        if (!com.voyra.crm.security.SystemActor.isActive()
                || principal.tenantId().equals(requestedAgentId)
                || requestedAgentId == null || requestedAgentId.isBlank()) {
            Tenant tenant = tenantRepository.findById(principal.tenantId())
                    .orElseThrow(() -> new IllegalStateException("Agency not found: " + principal.tenantId()));
            return new AuthorResolver.AuthorInfo(tenant.getId(), tenant.getOwnerName());
        }
        Agent agent = agentRepository.findByIdAndTenantId(requestedAgentId, principal.tenantId())
                .orElseThrow(() -> new IllegalArgumentException("Agent not found in this agency: " + requestedAgentId));
        return new AuthorResolver.AuthorInfo(agent.getId(), agent.getName());
    }

    /**
     * (a) the caller logged it, or (b) the caller is the service's assigned agent, or (c) the
     * caller manages the service's type - see {@link BookingAccessChecker}. Tried once with no
     * agent lookup at all (covers (a) and (b), which every existing booking test's fixtures
     * satisfy), and the agent is only loaded if that first, cheap check fails.
     */
    /**
     * A booking to look at: any agency user may read any of the agency's (owner ruling 2026-12-21). Only for reads that go
     * through {@link #viewOnly} and {@code BookingViewOnly}; everything else keeps {@link #findAccessibleBooking}.
     */
    public Booking findReadableBooking(String id) {
        return bookingRepository.findById(id)
                .orElseThrow(() -> new com.voyra.crm.exception.NotFoundException("Booking not found: " + id));
    }

    /** True of the bookings the caller may read but not change: another agent's, outside the services he handles. */
    public java.util.function.Predicate<Booking> viewOnly() {
        CustomUserPrincipal principal = SecurityContextUtil.getCurrentUserOrThrow();
        if (!principal.isAgent()) {
            return b -> false;
        }
        List<ServiceType> types = agentRepository.findById(principal.userId()).map(Agent::getManageableServices).orElse(List.of());
        return b -> !BookingAccessChecker.agentCanAccess(b, principal.userId(), types);
    }

    /** The booking's issued invoices (not drafts or cancelled ones), for anyone who may open it - an agent shares them with the client. */
    @Transactional(readOnly = true)
    public List<com.voyra.crm.dto.BookingInvoiceRow> issuedInvoices(String bookingId) {
        findAccessibleBooking(bookingId);
        return invoiceRepository.findByBookingId(bookingId).stream()
                .filter(i -> i.getStatus() != com.voyra.crm.enums.InvoiceLifecycle.DRAFT && i.getStatus() != com.voyra.crm.enums.InvoiceLifecycle.CANCELLED)
                .map(i -> new com.voyra.crm.dto.BookingInvoiceRow(i.getId(), i.getInvoiceNumber(), i.getInvoiceDate(), i.getGrandTotal(),
                        i.getCurrencyCode(), i.getStatus()))
                .toList();
    }

    public Booking findAccessibleBooking(String id) {
        Booking booking = findReadableBooking(id);
        CustomUserPrincipal principal = SecurityContextUtil.getCurrentUserOrThrow();
        if (!principal.isAgent()) {
            return booking;
        }
        String agentId = principal.userId();
        if (BookingAccessChecker.agentCanAccess(booking, agentId, List.of())) {
            return booking;
        }
        Agent agent = agentRepository.findById(agentId).orElse(null);
        List<ServiceType> manageableTypes = agent != null ? agent.getManageableServices() : List.of();
        if (!BookingAccessChecker.agentCanAccess(booking, agentId, manageableTypes)) {
            throw new AccessDeniedException("This booking is not accessible to you");
        }
        return booking;
    }

    private BookingResponse toResponse(Booking b) {
        InvoiceLineSource.Invoiced invoiced = invoiced(b.getId());
        com.voyra.crm.entity.Invoice draft = invoiceLineSource.draftOf(b.getId());
        java.util.Set<String> onDraft = draft == null ? java.util.Set.of() : invoiceLineSource.linesOf(draft, b.getId()).stream()
                .map(com.voyra.crm.entity.InvoiceLineItem::getBookingDocumentId).filter(java.util.Objects::nonNull)
                .collect(java.util.stream.Collectors.toSet());
        List<BookingDocument> docs = bookingDocumentRepository.findByBookingIdOrderBySortOrderAsc(b.getId());
        java.util.Set<String> approvedBills = approvedBillIds(docs);
        List<BookingDocumentResponse> documents = docs.stream().map(d -> toDocumentResponse(d, invoiced, onDraft, approvedBills)).toList();
        BigDecimal marginPercent = MarginCalculator.marginPercent(b.getNetCost(), b.getSellingPrice());
        boolean lowMargin = b.getSellingPrice() != null && b.getSellingPrice().compareTo(BigDecimal.ZERO) > 0
                && marginPercent.compareTo(lowMarginThreshold()) < 0;
        return BookingResponse.builder()
                .id(b.getId()).bookingNumber(b.getBookingNumber()).bookingRef(bookingRef(b.getBookingNumber()))
                .clientId(b.getClientId()).clientName(b.getClientName())
                .agentId(b.getAgentId()).agentName(b.getAgentName())
                .assignedByName(b.getAssignedById() != null ? b.getAssignedByName() : assignedByName(b))
                .accountantRemark(b.getAccountantRemark())
                .assignedById(b.getAssignedById()).issuedById(b.getIssuedById()).issuedByName(b.getIssuedByName())
                .actionedById(b.getActionedById()).actionedByName(b.getActionedByName())
                .purchaseCurrency(b.getPurchaseCurrency()).sellingCurrency(b.getSellingCurrency()).sellingRate(b.getSellingRate())
                .uninvoicedPrice(b.getBookingStatus() == BookingStatus.CANCELLED ? BigDecimal.ZERO
                        : b.getSellingPrice().subtract(invoiced.price()).max(BigDecimal.ZERO))
                .draftInvoiceId(draft != null ? draft.getId() : null)
                .leadId(b.getLeadId()).serviceId(b.getServiceId()).serviceType(b.getServiceType())
                .serviceLabel(b.getServiceLabel()).serviceAgentId(b.getServiceAgentId()).serviceAgentName(b.getServiceAgentName())
                .type(b.getType())
                .destination(b.getDestination()).pnr(b.getPnr()).platformBookingId(b.getPlatformBookingId()).ticketNo(b.getTicketNo())
                .airline(b.getAirline()).supplier(b.getSupplier()).vendorId(b.getVendorId()).journeyDate(b.getJourneyDate())
                .returnDate(b.getReturnDate()).tripType(b.getTripType()).notes(b.getNotes())
                .flightNumber(b.getFlightNumber()).flightFrom(b.getFlightFrom()).flightTo(b.getFlightTo())
                .flightCabin(b.getFlightCabin())
                .flightDepartTime(b.getFlightDepartTime()).flightArriveTime(b.getFlightArriveTime())
                .flightArriveDate(b.getFlightArriveDate())
                .hotelConfirmationNo(b.getHotelConfirmationNo()).hotelName(b.getHotelName()).hotelCity(b.getHotelCity())
                .hotelCountryCode(b.getHotelCountryCode())
                .hotelCheckIn(b.getHotelCheckIn()).hotelCheckOut(b.getHotelCheckOut())
                .hotelRoomType(b.getHotelRoomType()).hotelBoardBasis(b.getHotelBoardBasis()).hotelRooms(b.getHotelRooms())
                .visaApplicationNo(b.getVisaApplicationNo()).visaCountry(b.getVisaCountry())
                .visaAppliedDate(b.getVisaAppliedDate()).visaAppointmentDate(b.getVisaAppointmentDate())
                .visaIssuedDate(b.getVisaIssuedDate())
                .transferVoucherNo(b.getTransferVoucherNo()).transferVehicleType(b.getTransferVehicleType())
                .transferPickup(b.getTransferPickup()).transferDropoff(b.getTransferDropoff())
                .transferDate(b.getTransferDate()).transferTime(b.getTransferTime())
                .miscCategory(b.getMiscCategory())
                .insuranceType(b.getInsuranceType()).insuranceFromCountry(b.getInsuranceFromCountry()).insurancePersons(b.getInsurancePersons())
                .netCost(b.getNetCost())
                .sellingPrice(b.getSellingPrice()).profit(b.getProfit())
                .markupMode(b.getMarkupMode()).markupValue(b.getMarkupValue()).bookingStatus(b.getBookingStatus())
                .paymentStatus(b.getPaymentStatus()).bookingDate(b.getBookingDate())
                .cancelReason(b.getCancelReason()).refundStatus(b.getRefundStatus())
                .refundState(b.getRefundState()).refundAmount(b.getRefundAmount())
                .refundDueDate(b.getRefundDueDate()).refundedAt(b.getRefundedAt())
                .cancelledAt(b.getCancelledAt())
                .ticketingDeadline(b.getTicketingDeadline()).cancellationDeadline(b.getCancellationDeadline())
                .deadlineNote(b.getDeadlineNote())
                .createdDate(b.getCreatedDate())
                .primaryInvoiceId(b.getPrimaryInvoiceId())
                .invoicedTotalInr(b.getInvoicedTotalInr()).receivedTotalInr(b.getReceivedTotalInr())
                .refundedTotalInr(b.getRefundedTotalInr()).paymentStatusSource(b.getPaymentStatusSource())
                .cancellationSupplierCharge(b.getCancellationSupplierCharge()).cancellationAirlineCharge(b.getCancellationAirlineCharge())
                .cancellationAgencyFee(b.getCancellationAgencyFee())
                .customerRefundDue(b.getCustomerRefundDue()).supplierRefundExpected(b.getSupplierRefundExpected())
                .supplierRefundReceived(b.getSupplierRefundReceived())
                .supplierRefundClaimAmount(b.getSupplierRefundClaimAmount())
                .supplierRefundClaimBy(b.getSupplierRefundClaimBy())
                .cancellationType(b.getCancellationType())
                .refundCheckedAt(b.getRefundCheckedAt()).refundCheckedBy(b.getRefundCheckedBy())
                .verifiedAt(b.getVerifiedAt()).verifiedBy(b.getVerifiedBy())
                .documents(documents)
                .nextStep(com.voyra.crm.util.BookingNextStep.of(b, documents.size(), baseCurrency.code()))
                .internationalTrip(b.getInternationalTrip())
                .marginPercent(marginPercent).lowMargin(lowMargin)
                .passengers(toPassengerResponses(b.getId()))
                .build();
    }

    /**
     * Who gave the work: the agent or owner who created the booking's lead, else whoever created the
     * booking. shortcut: one or two lookups per booking row, like the rest of toResponse - batch them if
     * list pages grow past ~100.
     */
    private String assignedByName(Booking b) {
        if (b.getLeadId() != null) {
            com.voyra.crm.entity.Lead lead = leadRepository.findById(b.getLeadId()).orElse(null);
            if (lead != null && lead.getCreatedByName() != null && !lead.getCreatedByName().isBlank()) {
                return lead.getCreatedByName();
            }
            if (lead != null) {
                return userName(lead.getCreatedBy());
            }
        }
        return userName(b.getCreatedBy());
    }

    /** An agent's (or accountant's) name, or the owner's - an owner's user id is the agency id. */
    private String userName(String userId) {
        if (userId == null) {
            return null;
        }
        return agentRepository.findById(userId).map(Agent::getName)
                .or(() -> tenantRepository.findById(userId).map(Tenant::getOwnerName))
                .orElse(null);
    }

    /**
     * Accounts marks bookings verified (checked) without invoicing them, or undoes it; all or none. Verifying needs a
     * confirmed or completed booking; one already in the asked state is left alone. Record-only: no money moves.
     */
    @Transactional
    public List<BookingResponse> setVerified(List<String> bookingIds, boolean verified) {
        List<Booking> bookings = bookingIds.stream().distinct().map(id -> {
            bookingRepository.findByIdForUpdate(id);
            return findAccessibleBooking(id);
        }).toList();
        if (verified) {
            bookings.stream().filter(b -> b.getVerifiedAt() == null)
                    .filter(b -> b.getBookingStatus() != BookingStatus.CONFIRMED && b.getBookingStatus() != BookingStatus.COMPLETED)
                    .findFirst().ifPresent(b -> {
                        String ref = Objects.requireNonNullElse(bookingRef(b.getBookingNumber()), b.getId());
                        throw new com.voyra.crm.exception.BookingConflictException("NOT_VERIFIABLE", ref + " can't be verified: only a confirmed or completed booking can",
                                Map.of("bookingId", b.getId()));
                    });
        } else {
            // a booking on a draft invoice stays verified, so only a verified booking is ever issued (2026-12-02)
            bookings.stream().filter(b -> b.getVerifiedAt() != null && invoiceLineSource.draftOf(b.getId()) != null).findFirst().ifPresent(b -> {
                String ref = Objects.requireNonNullElse(bookingRef(b.getBookingNumber()), b.getId());
                throw new com.voyra.crm.exception.BookingConflictException("ON_DRAFT_INVOICE",
                        ref + " is on a draft invoice - cancel the draft before undoing verified", Map.of("bookingId", b.getId()));
            });
        }
        String by = authorResolver.resolveCurrentAuthor().name();
        for (Booking b : bookings) {
            if ((b.getVerifiedAt() != null) == verified) continue;
            Map<String, String> before = AuditSnapshot.of(b, "verifiedBy");
            b.setVerifiedAt(verified ? LocalDateTime.now() : null);
            b.setVerifiedBy(verified ? by : null);
            touch(b);
            bookingRepository.save(b);
            auditService.recordUpdate(AuditEntityType.BOOKING, b.getId(), labelFor(b), AuditSnapshot.diff(before, AuditSnapshot.of(b, "verifiedBy")));
        }
        return bookings.stream().map(this::toResponse).toList();
    }

    /** The accountant's own note on a booking; blank clears it. */
    @Transactional
    public BookingResponse updateAccountantRemark(String id, String remark) {
        Booking booking = findAccessibleBooking(id);
        Map<String, String> before = AuditSnapshot.of(booking, "accountantRemark");
        booking.setAccountantRemark(remark == null || remark.isBlank() ? null : remark.trim());
        touch(booking);
        bookingRepository.save(booking);
        auditService.recordUpdate(AuditEntityType.BOOKING, booking.getId(), labelFor(booking),
                AuditSnapshot.diff(before, AuditSnapshot.of(booking, "accountantRemark")));
        return toResponse(booking);
    }

    private static final String[] ISSUE_DETAILS = {"assignedByName", "issuedByName", "actionedByName",
            "purchaseCurrency", "sellingCurrency"};

    /**
     * The issue details recorded by hand on an issued booking (owner ruling 2026-11-20). Record-only: no money,
     * accounting, access or supplier state moves, so a Voyra booking takes them too and no change alert is raised.
     */
    @Transactional
    public BookingResponse updateIssueDetails(String id, com.voyra.crm.dto.BookingIssueDetailsRequest request) {
        Booking booking = findAccessibleBooking(id);
        if (booking.getBookingStatus() != BookingStatus.CONFIRMED && booking.getBookingStatus() != BookingStatus.COMPLETED) {
            throw new com.voyra.crm.exception.BookingConflictException("NOT_ISSUED",
                    "Issue details can be recorded once the booking is confirmed", Map.of());
        }
        String tenantId = SecurityContextUtil.getCurrentUserOrThrow().tenantId();
        Map<String, String> before = AuditSnapshot.of(booking, ISSUE_DETAILS);
        String assignedBy = blankToNull(request.getAssignedById());
        String issuedBy = blankToNull(request.getIssuedById());
        String actionedBy = blankToNull(request.getActionedById());
        booking.setAssignedById(assignedBy);
        booking.setAssignedByName(personName(tenantId, assignedBy, "assignedById"));
        booking.setIssuedById(issuedBy);
        booking.setIssuedByName(personName(tenantId, issuedBy, "issuedById"));
        booking.setActionedById(actionedBy);
        booking.setActionedByName(personName(tenantId, actionedBy, "actionedById"));
        booking.setPurchaseCurrency(blankToNull(request.getPurchaseCurrency()));
        String sellingCurrency = blankToNull(request.getSellingCurrency());
        if (!Objects.equals(sellingCurrency, booking.getSellingCurrency())) {
            if (invoiced(id).any() || invoiceLineSource.draftOf(id) != null) {
                throw new IllegalStateException("This booking is already on an invoice - its selling currency can't change");
            }
            booking.setSellingRate(null); // the rate was the old currency's
        }
        booking.setSellingCurrency(sellingCurrency);
        touch(booking);
        bookingRepository.save(booking);
        auditService.recordUpdate(AuditEntityType.BOOKING, booking.getId(), labelFor(booking),
                AuditSnapshot.diff(before, AuditSnapshot.of(booking, ISSUE_DETAILS)));
        return toResponse(booking);
    }

    /** A Miscellaneous booking's sub-category, trimmed; blank, or on another type, is none. */
    private static String miscCategory(BookingType type, String raw) {
        return type == BookingType.MISCELLANEOUS ? blankToNull(raw) : null;
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }

    /** The owner (user id = agency id) or one of this agency's staff, else a 400 on {@code field}. */
    private String personName(String tenantId, String userId, String field) {
        if (userId == null) {
            return null;
        }
        if (userId.equals(tenantId)) {
            return tenantRepository.findById(tenantId).map(Tenant::getOwnerName).orElse(null);
        }
        return agentRepository.findByIdAndTenantId(userId, tenantId).map(Agent::getName)
                .orElseThrow(() -> new com.voyra.crm.exception.FieldValidationException(field, "Pick someone from your agency"));
    }

    /** Paid to the booking's supplier so far. shortcut: one query per booking row, batch it if list pages grow past ~100. */
    /** The agency's own setting when present, else {@link #DEFAULT_LOW_MARGIN_THRESHOLD_PERCENT}. */
    private BigDecimal lowMarginThreshold() {
        String tenantId = SecurityContextUtil.getCurrentUserOrThrow().tenantId();
        Tenant tenant = tenantRepository.findById(tenantId).orElse(null);
        return tenant != null && tenant.getLowMarginThresholdPercent() != null
                ? tenant.getLowMarginThresholdPercent()
                : DEFAULT_LOW_MARGIN_THRESHOLD_PERCENT;
    }

    private List<BookingPassengerResponse> toPassengerResponses(String bookingId) {
        List<BookingPassenger> passengers = bookingPassengerRepository.findByBookingIdOrderBySortOrderAsc(bookingId);
        if (passengers.isEmpty()) {
            return List.of();
        }
        List<String> passengerIds = passengers.stream().map(BookingPassenger::getId).toList();
        Map<String, List<BookingSector>> sectorsByPassenger = bookingSectorRepository
                .findByBookingPassengerIdInOrderBySortOrderAsc(passengerIds).stream()
                .collect(java.util.stream.Collectors.groupingBy(BookingSector::getBookingPassengerId,
                        java.util.LinkedHashMap::new, java.util.stream.Collectors.toList()));
        return passengers.stream().map(p -> BookingPassengerResponse.builder()
                .id(p.getId()).leadMemberId(p.getLeadMemberId()).passengerName(p.getPassengerName())
                .paxType(p.getPaxType()).fareAmount(p.getFareAmount()).taxAmount(p.getTaxAmount())
                .sectors(sectorsByPassenger.getOrDefault(p.getId(), List.of()).stream()
                        .map(s -> BookingSectorResponse.builder()
                                .id(s.getId()).sectorFrom(s.getSectorFrom()).sectorTo(s.getSectorTo())
                                .flightNumber(s.getFlightNumber()).travelDate(s.getTravelDate())
                                .cabinClass(s.getCabinClass())
                                .build())
                        .toList())
                .build())
                .toList();
    }

    /** Replaces the whole passenger (and sector) list for a booking - same save-the-whole-set
     *  semantics as an invoice's lines. Existing sectors are deleted by passenger id since a
     *  passenger's own id is regenerated on every replace, not reused. */
    private void replacePassengers(String bookingId, List<BookingPassengerRequest> requests) {
        deletePassengers(bookingId);
        LocalDateTime now = LocalDateTime.now();
        String actor = SecurityContextUtil.getCurrentUserOrThrow().userId();
        int sortOrder = 0;
        for (BookingPassengerRequest req : requests) {
            BookingPassenger passenger = BookingPassenger.builder()
                    .id(UniqueIdResolver.resolve(bookingPassengerRepository::existsById))
                    .bookingId(bookingId)
                    .leadMemberId(req.getLeadMemberId())
                    .passengerName(req.getPassengerName())
                    .paxType(req.getPaxType())
                    .fareAmount(req.getFareAmount())
                    .taxAmount(req.getTaxAmount() != null ? req.getTaxAmount() : java.math.BigDecimal.ZERO)
                    .sortOrder(sortOrder++)
                    .createdAt(now)
                    .createdBy(actor)
                    .build();
            bookingPassengerRepository.save(passenger);

            if (req.getSectors() != null) {
                int sectorOrder = 0;
                List<BookingSector> sectors = new ArrayList<>();
                for (BookingSectorRequest sReq : req.getSectors()) {
                    sectors.add(BookingSector.builder()
                            .id(UniqueIdResolver.resolve(bookingSectorRepository::existsById))
                            .bookingPassengerId(passenger.getId())
                            .sortOrder(sectorOrder++)
                            .sectorFrom(sReq.getSectorFrom())
                            .sectorTo(sReq.getSectorTo())
                            .flightNumber(sReq.getFlightNumber())
                            .travelDate(sReq.getTravelDate())
                            .cabinClass(sReq.getCabinClass())
                            .createdAt(now)
                            .build());
                }
                bookingSectorRepository.saveAll(sectors);
            }
        }
    }

    private void deletePassengers(String bookingId) {
        List<String> passengerIds = bookingPassengerRepository.findByBookingIdOrderBySortOrderAsc(bookingId)
                .stream().map(BookingPassenger::getId).toList();
        if (!passengerIds.isEmpty()) {
            bookingSectorRepository.deleteByBookingPassengerIdIn(passengerIds);
        }
        bookingPassengerRepository.deleteByBookingId(bookingId);
    }

    @Transactional(readOnly = true)
    public List<BookingCostComponentResponse> listCostComponents(String bookingId) {
        findAccessibleBooking(bookingId);
        return toCostComponentResponses(bookingId);
    }

    /**
     * Replaces the whole cost-component list for a booking - same save-the-whole-set semantics
     * as {@link #replacePassengers}. When the resulting list is non-empty, {@code booking.netCost}
     * (and the profit derived from it) is recomputed as the live-synced sum of the components'
     * {@code netCostInr} in this same transaction (Decision 7, Rule 7.3). {@code booking.vendorId}
     * is left untouched - it stays the primary-vendor snapshot for list screens. Clearing the list
     * back to empty deliberately leaves {@code booking.netCost} at its last value rather than
     * zeroing it - an explicit "no components" state should not silently erase a manually-entered
     * cost.
     */
    @Transactional
    public List<BookingCostComponentResponse> replaceCostComponents(String bookingId, List<BookingCostComponentRequest> requests) {
        Booking booking = findWritableBooking(bookingId);
        bookingCostComponentRepository.deleteByBookingId(bookingId);

        LocalDateTime now = LocalDateTime.now();
        String actor = SecurityContextUtil.getCurrentUserOrThrow().userId();
        List<BookingCostComponent> components = new ArrayList<>();
        int sortOrder = 0;
        for (BookingCostComponentRequest req : requests) {
            BigDecimal netCost = req.getNetCost() != null ? req.getNetCost() : BigDecimal.ZERO;
            com.voyra.crm.util.FxMath.Converted inBase = com.voyra.crm.util.FxMath.toBase(
                    req.getCurrencyCode(), netCost, req.getFxRateToInr(), baseCurrency.code());
            String currencyCode = inBase.currency();
            BigDecimal fxRate = inBase.rate();
            String vendorName = null;
            if (req.getVendorId() != null && !req.getVendorId().isBlank()) {
                vendorName = vendorRepository.findById(req.getVendorId()).map(Vendor::getName).orElse(null);
            }

            components.add(BookingCostComponent.builder()
                    .id(UniqueIdResolver.resolve(bookingCostComponentRepository::existsById))
                    .bookingId(bookingId)
                    .bookingPassengerId(req.getBookingPassengerId())
                    .serviceType(req.getServiceType())
                    .vendorId(req.getVendorId())
                    .vendorName(vendorName)
                    .description(req.getDescription())
                    .netCost(netCost)
                    .currencyCode(currencyCode)
                    .fxRateToInr(fxRate)
                    .netCostInr(netCost.multiply(fxRate).setScale(2, java.math.RoundingMode.HALF_UP))
                    .dueDate(req.getDueDate())
                    .sortOrder(sortOrder++)
                    .createdAt(now)
                    .createdBy(actor)
                    .build());
        }
        bookingCostComponentRepository.saveAll(components);

        if (!components.isEmpty()) {
            boolean alreadyConfirmed = booking.getBookingStatus() == BookingStatus.CONFIRMED;
            BigDecimal recomputedNetCost = components.stream()
                    .map(BookingCostComponent::getNetCostInr)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            Map<String, String> before = AuditSnapshot.of(booking, AUDITED);
            booking.setNetCost(recomputedNetCost);
            booking.setProfit(computeProfit(booking.getSellingPrice(), recomputedNetCost, booking.getCommission()));
            touch(booking);
            bookingRepository.save(booking);
            List<AuditChange> changes = AuditSnapshot.diff(before, AuditSnapshot.of(booking, AUDITED));
            auditService.recordUpdate(AuditEntityType.BOOKING, booking.getId(), labelFor(booking), changes);
            // Net cost and profit just moved under an already-confirmed booking - the same
            // accounting-workbench notification a direct edit of those fields raises.
            if (alreadyConfirmed) {
                raiseChangeAlerts(booking, changes);
            }
        }

        log.info("Booking cost components replaced: bookingId={}, count={}", bookingId, components.size());
        return toCostComponentResponses(bookingId);
    }

    private List<BookingCostComponentResponse> toCostComponentResponses(String bookingId) {
        return bookingCostComponentRepository.findByBookingIdOrderBySortOrder(bookingId).stream()
                .map(c -> BookingCostComponentResponse.builder()
                        .id(c.getId()).bookingPassengerId(c.getBookingPassengerId())
                        .serviceType(c.getServiceType()).vendorId(c.getVendorId()).vendorName(c.getVendorName())
                        .description(c.getDescription()).netCost(c.getNetCost())
                        .currencyCode(c.getCurrencyCode()).fxRateToInr(c.getFxRateToInr()).netCostInr(c.getNetCostInr())
                        .dueDate(c.getDueDate()).sortOrder(c.getSortOrder())
                        .build())
                .toList();
    }

    /** The vouchers' supplier bills that are past approval - their money can no longer change. */
    java.util.Set<String> approvedBillIds(List<BookingDocument> docs) {
        List<String> ids = docs.stream().map(BookingDocument::getSupplierInvoiceId).filter(java.util.Objects::nonNull).toList();
        if (ids.isEmpty()) return java.util.Set.of();
        return supplierInvoiceRepository.findAllById(ids).stream()
                .filter(i -> i.getStatus() != com.voyra.crm.enums.SupplierInvoiceStatus.DRAFT
                        && i.getStatus() != com.voyra.crm.enums.SupplierInvoiceStatus.PENDING_APPROVAL
                        && i.getStatus() != com.voyra.crm.enums.SupplierInvoiceStatus.CANCELLED)
                .map(com.voyra.crm.entity.SupplierInvoice::getId).collect(java.util.stream.Collectors.toSet());
    }

    static BookingDocumentResponse toDocumentResponse(BookingDocument d, InvoiceLineSource.Invoiced invoiced,
                                                      java.util.Set<String> onDraft, java.util.Set<String> approvedBills) {
        return BookingDocumentResponse.builder()
                .details(d.getDetails()).travellers(d.getTravellers()).legs(d.getLegs()).reissueHistory(d.getReissueHistory()).invoiced(invoiced.covers(d)).onDraft(onDraft.contains(d.getId()))
                .billApproved(d.getSupplierInvoiceId() != null && approvedBills.contains(d.getSupplierInvoiceId()))
                .id(d.getId()).bookingId(d.getBookingId()).docType(d.getDocType())
                .referenceNumber(d.getReferenceNumber()).issuedDate(d.getIssuedDate())
                .hasFile(d.getFileKey() != null).fileName(d.getFileName())
                .notes(d.getNotes()).paymentMode(d.getPaymentMode()).paymentRef(d.getPaymentRef()).paymentBank(d.getPaymentBank()).createdAt(d.getCreatedAt())
                .netCost(d.getNetCost()).sellingPrice(d.getSellingPrice())
                .markupMode(d.getMarkupMode()).markupValue(d.getMarkupValue()).vendorId(d.getVendorId()).supplierInvoiceId(d.getSupplierInvoiceId())
                .purchaseCurrency(d.getPurchaseCurrency()).purchasePrice(d.getPurchasePrice()).purchaseRate(d.getPurchaseRate())
                .markupCurrency(d.getMarkupCurrency()).markupInput(d.getMarkupInput()).markupRate(d.getMarkupRate())
                .charges(d.getCharges()).commissionMode(d.getCommissionMode()).commissionValue(d.getCommissionValue())
                .supplierTdsRate(d.getSupplierTdsRate()).commission(d.getCommission()).supplierTds(d.getSupplierTds())
                .commissionInr(d.getCommissionInr())
                .build();
    }

    private String generateUniqueBookingId() {
        return UniqueIdResolver.resolve(bookingRepository::existsById);
    }

    private static BigDecimal nzMoney(BigDecimal v) {
        return v != null ? v : BigDecimal.ZERO;
    }
}
