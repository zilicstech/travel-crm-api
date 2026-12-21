package com.voyra.crm.service;

import com.voyra.crm.dto.CancelRequestResponse;
import com.voyra.crm.dto.CancellationDetailResponse;
import com.voyra.crm.dto.CancellationFollowUpRequest;
import com.voyra.crm.dto.CancellationFollowUpResponse;
import com.voyra.crm.dto.CancellationFollowUpUpdateRequest;
import com.voyra.crm.dto.CancellationRowResponse;
import com.voyra.crm.dto.PagedResponse;
import com.voyra.crm.entity.Agent;
import com.voyra.crm.entity.Booking;
import com.voyra.crm.entity.BookingDocument;
import com.voyra.crm.entity.CancellationFollowUp;
import com.voyra.crm.entity.PlatformCancelRequest;
import com.voyra.crm.entity.Tenant;
import com.voyra.crm.enums.BookingStatus;
import com.voyra.crm.enums.CancelRequestStatus;
import com.voyra.crm.enums.CancellationFollowUpKind;
import com.voyra.crm.enums.FollowUpStatus;
import com.voyra.crm.enums.UserType;
import com.voyra.crm.exception.BookingConflictException;
import com.voyra.crm.exception.FieldValidationException;
import com.voyra.crm.exception.NotFoundException;
import com.voyra.crm.repository.AgentRepository;
import com.voyra.crm.repository.BookingRepository;
import com.voyra.crm.repository.CancellationFollowUpRepository;
import com.voyra.crm.repository.PlatformCancelRequestRepository;
import com.voyra.crm.repository.TenantRepository;
import com.voyra.crm.repository.spec.BookingSpecifications;
import com.voyra.crm.repository.spec.CancellationSpecifications;
import com.voyra.crm.security.CustomUserPrincipal;
import com.voyra.crm.security.SecurityContextUtil;
import com.voyra.crm.service.booking.PlatformCancelRequestService;
import com.voyra.crm.util.CancellationStatusRules;
import com.voyra.crm.util.FinancialYear;
import com.voyra.crm.util.UniqueIdResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The Cancellations tab: every booking that is cancelled, has a Voyra cancel request or has a cancellation follow-up,
 * with a status worked out from those facts ({@link CancellationStatusRules}), plus the follow-ups people add. The
 * caller's booking scope applies (an agent sees the bookings he may open); Voyra requests are read in their agency view.
 */
@Service
@RequiredArgsConstructor
public class CancellationService {

    /** Which bookings a list shows: everything, what still needs someone, or what is due today or earlier. */
    public enum View { OPEN, DUE, ALL }

    private static final Sort NEWEST = Sort.by(Sort.Direction.DESC, "bookingNumber");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH);

    private final BookingRepository bookingRepository;
    private final com.voyra.crm.repository.BookingDocumentRepository documentRepository;
    private final com.voyra.crm.repository.BookingPassengerRepository passengerRepository;
    private final CancellationFollowUpRepository followUpRepository;
    private final PlatformCancelRequestRepository requestRepository;
    private final PlatformCancelRequestService requestService;
    private final BookingService bookingService;
    private final BookingActivityService activityService;
    private final AgentRepository agentRepository;
    private final TenantRepository tenantRepository;
    private final AuthorResolver authorResolver;
    Clock clock = Clock.systemUTC();

    @Transactional(readOnly = true)
    public PagedResponse<CancellationRowResponse> list(View view, String query, String assignedTo, boolean everyone, Pageable pageable) {
        LocalDate today = today();
        String tenantId = SecurityContextUtil.getCurrentUserOrThrow().tenantId();
        Specification<Booking> spec = Specification.where(everyone ? null : scope()).and(switch (view) {
            case ALL -> CancellationSpecifications.onTab(tenantId);
            case OPEN -> CancellationSpecifications.open(tenantId);
            case DUE -> CancellationSpecifications.due(tenantId, today);
        });
        if (query != null && !query.isBlank()) {
            spec = spec.and(BookingSpecifications.searchMatches(query));
        }
        if (assignedTo != null && !assignedTo.isBlank()) {
            spec = spec.and(CancellationSpecifications.openFollowUpAssignedTo(assignedTo));
        }
        if (view == View.DUE) {
            // shortcut: due rows are sorted by their earliest due date in memory; fine while a desk has tens due, page in SQL past ~500
            List<CancellationRowResponse> rows = rows(bookingRepository.findAll(spec, NEWEST), today).stream()
                    .sorted(Comparator.comparing((CancellationRowResponse r) -> r.getNextFollowUp() == null ? today : r.getNextFollowUp().getDueDate()))
                    .toList();
            int from = (int) Math.min(pageable.getOffset(), rows.size());
            Page<CancellationRowResponse> page = new PageImpl<>(rows.subList(from, Math.min(from + pageable.getPageSize(), rows.size())), pageable, rows.size());
            return PagedResponse.from(page, Function.identity());
        }
        Page<Booking> page = bookingRepository.findAll(spec, org.springframework.data.domain.PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), NEWEST));
        List<CancellationRowResponse> mapped = rows(page.getContent(), today);
        return PagedResponse.from(new PageImpl<>(mapped, page.getPageable(), page.getTotalElements()), Function.identity());
    }

    @Transactional(readOnly = true)
    public CancellationDetailResponse detail(String bookingId) {
        Booking b = bookingService.findReadableBooking(bookingId);
        List<CancellationFollowUp> followUps = followUpRepository.findByBookingIdOrderByDueDateAscCreatedAtAsc(bookingId);
        List<CancelRequestResponse> requests = b.getPlatformBookingId() == null ? List.of() : requestService.listForCrmBooking(b.getPlatformBookingId());
        CancelRequestStatus newest = requests.isEmpty() ? null : requests.get(requests.size() - 1).status();
        CancellationDetailResponse detail = CancellationDetailResponse.builder()
                .row(withPassengers(row(b, newest, followUps, documentRepository.findByBookingIdOrderBySortOrderAsc(bookingId), today()),
                        passengerRepository.findByBookingIdOrderBySortOrderAsc(bookingId)))
                .followUps(followUps.stream().map(CancellationService::view).toList())
                .voyraRequests(requests)
                .activity(activityService.list(bookingId))
                .build();
        return bookingService.viewOnly().test(b) ? com.voyra.crm.util.BookingViewOnly.redact(detail) : detail;
    }

    /**
     * A cancellation scheduled for a later date needs a live booking with no Voyra request under way; a plain follow-up
     * needs the booking to have a cancellation to follow up (cancelled, a Voyra request, or a scheduled cancellation).
     */
    @Transactional
    public CancellationFollowUpResponse addFollowUp(String bookingId, CancellationFollowUpRequest r) {
        Booking b = bookingService.findAccessibleBooking(bookingId);
        LocalDate today = today();
        LocalDate due = dueDate(r.getDueDate(), r.getInDays(), today);
        boolean cancelled = b.getBookingStatus() == BookingStatus.CANCELLED;
        boolean requestActive = b.getPlatformBookingId() != null
                && requestRepository.existsByPlatformBookingIdAndStatusIn(b.getPlatformBookingId(), CancelRequestStatus.ACTIVE);
        List<CancellationFollowUp> existing = followUpRepository.findByBookingIdOrderByDueDateAscCreatedAtAsc(bookingId);
        if (r.getKind() == CancellationFollowUpKind.SCHEDULED_CANCEL && (cancelled || requestActive)) {
            throw new BookingConflictException("NOT_CANCELLABLE", "This booking is already cancelled or being cancelled", Map.of());
        }
        boolean hasRequest = b.getPlatformBookingId() != null
                && !requestRepository.findByPlatformBookingIdOrderByCreatedAtAsc(b.getPlatformBookingId()).isEmpty();
        boolean onTab = (cancelled && !BookingService.isFailCancelled(b)) || hasRequest
                || existing.stream().anyMatch(f -> f.getKind() == CancellationFollowUpKind.SCHEDULED_CANCEL);
        if (r.getKind() == CancellationFollowUpKind.FOLLOW_UP && !onTab) {
            throw new BookingConflictException("NO_CANCELLATION", "Schedule or request a cancellation first", Map.of());
        }
        AuthorResolver.AuthorInfo by = authorResolver.resolveCurrentAuthor();
        String assignee = r.getAssignedAgentId() == null || r.getAssignedAgentId().isBlank() ? by.id() : r.getAssignedAgentId();
        CancellationFollowUp saved = followUpRepository.save(CancellationFollowUp.builder()
                .id(UniqueIdResolver.resolve(followUpRepository::existsById))
                .bookingId(bookingId).kind(r.getKind()).dueDate(due).note(blankToNull(r.getNote()))
                .assignedAgentId(assignee).assignedAgentName(assigneeName(assignee))
                .status(FollowUpStatus.OPEN).createdBy(by.id()).createdByName(by.name()).createdAt(LocalDateTime.now())
                .build());
        activityService.record(bookingId, r.getKind() == CancellationFollowUpKind.SCHEDULED_CANCEL ? "CANCELLATION_SCHEDULED" : "CANCELLATION_FOLLOW_UP",
                (r.getKind() == CancellationFollowUpKind.SCHEDULED_CANCEL ? "Cancellation scheduled for " : "Follow-up added for ")
                        + DAY.format(due) + ", " + saved.getAssignedAgentName() + withNote(saved.getNote()));
        return view(saved);
    }

    /** Moves, reassigns or re-notes an open follow-up. */
    @Transactional
    public CancellationFollowUpResponse updateFollowUp(String bookingId, String followUpId, CancellationFollowUpUpdateRequest r) {
        bookingService.findAccessibleBooking(bookingId);
        CancellationFollowUp f = openFollowUp(bookingId, followUpId);
        StringBuilder text = new StringBuilder();
        if (r.getDueDate() != null && !r.getDueDate().equals(f.getDueDate())) {
            f.setDueDate(dueDate(r.getDueDate(), null, today()));
            text.append("moved to ").append(DAY.format(f.getDueDate()));
        }
        if (r.getAssignedAgentId() != null && !r.getAssignedAgentId().isBlank() && !r.getAssignedAgentId().equals(f.getAssignedAgentId())) {
            f.setAssignedAgentName(assigneeName(r.getAssignedAgentId()));
            f.setAssignedAgentId(r.getAssignedAgentId());
            text.append(text.isEmpty() ? "" : ", ").append("given to ").append(f.getAssignedAgentName());
        }
        if (r.getNote() != null && !Objects.equals(blankToNull(r.getNote()), f.getNote())) {
            f.setNote(blankToNull(r.getNote()));
            text.append(text.isEmpty() ? "" : ", ").append("note changed").append(withNote(f.getNote()));
        }
        if (!text.isEmpty()) {
            activityService.record(bookingId, "CANCELLATION_FOLLOW_UP_CHANGED", label(f) + " " + text);
        }
        return view(followUpRepository.save(f));
    }

    /** Done is final: a scheduled cancellation closed without a cancel means the booking was kept. */
    @Transactional
    public CancellationFollowUpResponse completeFollowUp(String bookingId, String followUpId) {
        bookingService.findAccessibleBooking(bookingId);
        CancellationFollowUp f = openFollowUp(bookingId, followUpId);
        AuthorResolver.AuthorInfo by = authorResolver.resolveCurrentAuthor();
        f.setStatus(FollowUpStatus.DONE);
        f.setDoneBy(by.id());
        f.setDoneByName(by.name());
        f.setDoneAt(LocalDateTime.now());
        activityService.record(bookingId, "CANCELLATION_FOLLOW_UP_DONE", label(f) + " of " + DAY.format(f.getDueDate()) + " done");
        return view(followUpRepository.save(f));
    }

    /** Marks a cancelled booking's refund processed (it leaves the Open list), or undoes that; recorded in its activity. */
    @Transactional
    public CancellationRowResponse setRefundProcessed(String bookingId, boolean processed) {
        bookingRepository.findByIdForUpdate(bookingId);
        Booking b = bookingService.findAccessibleBooking(bookingId);
        if (b.getBookingStatus() != BookingStatus.CANCELLED && b.getPartlyCancelledAt() == null) {
            throw new IllegalStateException("Only a cancelled booking's refund can be marked processed");
        }
        if ((b.getRefundProcessedAt() != null) != processed) {
            String by = authorResolver.resolveCurrentAuthor().name();
            b.setRefundProcessedAt(processed ? LocalDateTime.now() : null);
            b.setRefundProcessedBy(processed ? by : null);
            bookingRepository.save(b);
            activityService.record(bookingId, processed ? "REFUND_PROCESSED" : "REFUND_REOPENED",
                    processed ? "Marked the refund processed" : "Reopened the refund");
        }
        return detail(bookingId).getRow();
    }

    // ---- rows

    private List<CancellationRowResponse> rows(List<Booking> bookings, LocalDate today) {
        List<String> ids = bookings.stream().map(Booking::getId).toList();
        Map<String, List<CancellationFollowUp>> followUps = ids.isEmpty() ? Map.of()
                : followUpRepository.findByBookingIdInOrderByDueDateAscCreatedAtAsc(ids).stream()
                        .collect(Collectors.groupingBy(CancellationFollowUp::getBookingId));
        List<String> platformIds = bookings.stream().map(Booking::getPlatformBookingId).filter(Objects::nonNull).toList();
        // ordered oldest first, so the last one per booking is its newest request
        Map<String, CancelRequestStatus> newest = platformIds.isEmpty() ? Map.of()
                : requestRepository.findByPlatformBookingIdInOrderByCreatedAtAsc(platformIds).stream()
                        .collect(Collectors.toMap(PlatformCancelRequest::getPlatformBookingId, PlatformCancelRequest::getStatus, (a, b) -> b));
        Map<String, List<BookingDocument>> documents = ids.isEmpty() ? Map.of()
                : documentRepository.findByBookingIdInOrderBySortOrderAsc(ids).stream().collect(Collectors.groupingBy(BookingDocument::getBookingId));
        Map<String, List<com.voyra.crm.entity.BookingPassenger>> pax = ids.isEmpty() ? Map.of()
                : passengerRepository.findByBookingIdInOrderBySortOrderAsc(ids).stream()
                        .collect(Collectors.groupingBy(com.voyra.crm.entity.BookingPassenger::getBookingId));
        java.util.function.Predicate<Booking> viewOnly = bookingService.viewOnly();
        return bookings.stream()
                .map(b -> viewOnlyRow(viewOnly.test(b), withPassengers(row(b, b.getPlatformBookingId() == null ? null : newest.get(b.getPlatformBookingId()),
                        followUps.getOrDefault(b.getId(), List.of()), documents.getOrDefault(b.getId(), List.of()), today),
                        pax.getOrDefault(b.getId(), List.of()))))
                .toList();
    }

    private static CancellationRowResponse viewOnlyRow(boolean viewOnly, CancellationRowResponse row) {
        return viewOnly ? com.voyra.crm.util.BookingViewOnly.redact(row) : row;
    }

    /** A booking whose vouchers name nobody (a Voyra hotel) shows the booking's own passengers. */
    static CancellationRowResponse withPassengers(CancellationRowResponse row, List<com.voyra.crm.entity.BookingPassenger> pax) {
        if (row.getPassengers().isEmpty()) {
            row.setPassengers(pax.stream().map(com.voyra.crm.entity.BookingPassenger::getPassengerName).filter(Objects::nonNull).distinct().toList());
        }
        return row;
    }

    /** The ticket's route: its first e-ticket's legs (⇄ when it comes back to where it started), else the booking's own. */
    static String sector(Booking b, List<BookingDocument> documents) {
        if (b.getType() != com.voyra.crm.enums.BookingType.FLIGHT) return null;
        List<com.voyra.crm.dto.VoucherLeg> legs = documents.stream()
                .filter(d -> d.getDocType() == com.voyra.crm.enums.BookingDocumentType.E_TICKET && d.getLegs() != null && !d.getLegs().isEmpty())
                .map(BookingDocument::getLegs).findFirst().orElse(List.of());
        String from = legs.isEmpty() ? b.getFlightFrom() : legs.get(0).getFrom();
        String to = legs.isEmpty() ? b.getFlightTo() : legs.get(legs.size() - 1).getTo();
        int back = com.voyra.crm.util.VoucherTrip.returnStart(legs);
        if (back > 0) {
            return from + " ⇄ " + legs.get(back - 1).getTo();
        }
        if (legs.size() > 1 && Objects.equals(from, to)) {
            // out and back: the outbound ends before the longest wait between two flights
            int turn = 0;
            long longest = -1;
            for (int i = 0; i < legs.size() - 1; i++) {
                long wait = java.time.temporal.ChronoUnit.DAYS.between(legs.get(i).getTravelDate(), legs.get(i + 1).getTravelDate());
                if (wait > longest) {
                    longest = wait;
                    turn = i;
                }
            }
            return from + " ⇄ " + legs.get(turn).getTo();
        }
        return from == null && to == null ? null : Objects.toString(from, "?") + " → " + Objects.toString(to, "?");
    }

    private static String pnr(Booking b, List<BookingDocument> documents) {
        return java.util.stream.Stream.concat(
                        java.util.stream.Stream.of(b.getPnr(), b.getHotelConfirmationNo(), b.getVisaApplicationNo(), b.getTransferVoucherNo()),
                        documents.stream().map(BookingDocument::getReferenceNumber))
                .filter(r -> r != null && !r.isBlank()).findFirst().orElse(null);
    }

    private static CancellationRowResponse row(Booking b, CancelRequestStatus newest, List<CancellationFollowUp> followUps,
                                               List<BookingDocument> documents, LocalDate today) {
        CancellationFollowUp next = followUps.stream().filter(f -> f.getStatus() == FollowUpStatus.OPEN)
                .min(Comparator.comparing(CancellationFollowUp::getDueDate)).orElse(null);
        return CancellationRowResponse.builder()
                .bookingId(b.getId()).bookingRef(BookingService.bookingRef(b.getBookingNumber())).type(b.getType())
                .clientName(b.getClientName()).destination(b.getDestination()).travelDate(b.getDepartureDate()).agentName(b.getAgentName())
                .status(CancellationStatusRules.of(b, newest, followUps, today))
                .followUpDue(CancellationStatusRules.followUpDue(followUps, today))
                .nextFollowUp(next == null ? null : view(next))
                .voyraRequestStatus(newest)
                .cancelledAt(b.getCancelledAt() != null ? b.getCancelledAt() : b.getPartlyCancelledAt())
                .cancellationCharges(nz(b.getCancellationSupplierCharge()).add(nz(b.getCancellationAgencyFee())))
                .customerRefundDue(nz(b.getCustomerRefundDue())).refundedToClient(nz(b.getRefundedTotalInr()))
                .supplierRefundExpected(nz(b.getSupplierRefundExpected())).supplierRefundReceived(nz(b.getSupplierRefundReceived()))
                .crossChecked(b.getRefundCheckedAt() != null)
                .refundProcessedAt(b.getRefundProcessedAt()).refundProcessedBy(b.getRefundProcessedBy())
                .sector(sector(b, documents)).pnr(pnr(b, documents)).vendorName(b.getSupplier())
                .passengers(documents.stream().filter(d -> d.getTravellers() != null).flatMap(d -> d.getTravellers().stream())
                        .filter(t -> t.getName() != null)
                        .map(t -> Boolean.TRUE.equals(t.getCancelled()) ? t.getName() + " (cancelled)" : t.getName()).distinct().toList())
                .issuedOn(documents.stream().map(BookingDocument::getIssuedDate).filter(Objects::nonNull).min(LocalDate::compareTo).orElse(null))
                .build();
    }

    private static CancellationFollowUpResponse view(CancellationFollowUp f) {
        return CancellationFollowUpResponse.builder()
                .id(f.getId()).kind(f.getKind()).dueDate(f.getDueDate()).note(f.getNote())
                .assignedAgentId(f.getAssignedAgentId()).assignedAgentName(f.getAssignedAgentName()).status(f.getStatus())
                .createdByName(f.getCreatedByName()).createdAt(f.getCreatedAt()).doneByName(f.getDoneByName()).doneAt(f.getDoneAt())
                .build();
    }

    // ---- helpers

    /** An agent sees the bookings he may open; the owner and the accountant see them all (null: no narrowing). */
    private Specification<Booking> scope() {
        CustomUserPrincipal p = SecurityContextUtil.getCurrentUserOrThrow();
        if (!p.isAgent()) {
            return null;
        }
        Agent agent = agentRepository.findById(p.userId()).orElseThrow(() -> new IllegalStateException("Agent not found: " + p.userId()));
        return BookingSpecifications.accessibleToAgent(p.userId(), agent.getManageableServices());
    }

    private CancellationFollowUp openFollowUp(String bookingId, String followUpId) {
        CancellationFollowUp f = followUpRepository.findByIdAndBookingId(followUpId, bookingId)
                .orElseThrow(() -> new NotFoundException("Follow-up not found: " + followUpId));
        if (f.getStatus() != FollowUpStatus.OPEN) {
            throw new BookingConflictException("FOLLOW_UP_DONE", "This follow-up is already done", Map.of());
        }
        return f;
    }

    private static LocalDate dueDate(LocalDate date, Integer inDays, LocalDate today) {
        if ((date == null) == (inDays == null)) {
            throw new FieldValidationException("dueDate", "Pick a date, or after how many days");
        }
        LocalDate due = date != null ? date : today.plusDays(inDays);
        if (due.isBefore(today)) {
            throw new FieldValidationException("dueDate", "Pick today or a later date");
        }
        return due;
    }

    /** The owner (user id = agency id) or an active agent of this agency, else a 400. */
    private String assigneeName(String userId) {
        String tenantId = SecurityContextUtil.getCurrentUserOrThrow().tenantId();
        if (userId.equals(tenantId)) {
            return tenantRepository.findById(tenantId).map(Tenant::getOwnerName).orElseThrow();
        }
        return agentRepository.findByIdAndTenantId(userId, tenantId)
                .filter(a -> a.getUserRole() == UserType.AGENT && Boolean.TRUE.equals(a.getIsActive()))
                .map(Agent::getName)
                .orElseThrow(() -> new FieldValidationException("assignedAgentId", "Pick the owner or an active agent"));
    }

    private static String label(CancellationFollowUp f) {
        return f.getKind() == CancellationFollowUpKind.SCHEDULED_CANCEL ? "Scheduled cancellation" : "Follow-up";
    }

    private static String withNote(String note) {
        return note == null ? "" : ": " + note;
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private LocalDate today() {
        return FinancialYear.dateOf(clock.instant());
    }
}
