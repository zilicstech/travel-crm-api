package com.voyra.crm.service;

import com.voyra.crm.dto.AuditChange;
import com.voyra.crm.dto.VisaExpiringResponse;
import com.voyra.crm.dto.VisaFollowUpRequest;
import com.voyra.crm.dto.VisaFollowUpResponse;
import com.voyra.crm.entity.Visa;
import com.voyra.crm.entity.VisaFollowUp;
import com.voyra.crm.enums.AuditEntityType;
import com.voyra.crm.enums.FollowUpStatus;
import com.voyra.crm.enums.VisaFollowUpOutcome;
import com.voyra.crm.exception.BookingConflictException;
import com.voyra.crm.exception.FieldValidationException;
import com.voyra.crm.exception.NotFoundException;
import com.voyra.crm.repository.VisaFollowUpRepository;
import com.voyra.crm.repository.VisaRepository;
import com.voyra.crm.security.CustomUserPrincipal;
import com.voyra.crm.security.SecurityContextUtil;
import com.voyra.crm.util.FinancialYear;
import com.voyra.crm.util.UniqueIdResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Visa expiry (client 2026-12-15): the team tells a client 15 days before their visa expires; what the client then asks for
 * (extension, visa change, country exit) is a follow-up on the dashboard until it is marked accomplished. A case leaves the
 * expiring list once its client has been told, and returns when the visa is extended and the new date nears. Agents see their own cases, the owner every case.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class VisaFollowUpService {

    /** How many days before expiry the team starts telling the client (client's own practice). */
    static final int NOTICE_DAYS = 15;
    /** An expired visa nobody told the client about stays listed this long, so old cases do not flood the list. */
    static final int EXPIRED_DAYS = 30;

    private final VisaRepository visaRepository;
    private final VisaFollowUpRepository followUpRepository;
    private final VisaService visaService;
    private final AuditService auditService;
    private final AuthorResolver authorResolver;
    Clock clock = Clock.systemUTC();

    @Transactional(readOnly = true)
    public List<VisaExpiringResponse> expiring() {
        LocalDate today = FinancialYear.dateOf(clock.instant());
        return visaRepository.findExpiringUntold(today.minusDays(EXPIRED_DAYS), today.plusDays(NOTICE_DAYS), agentScope()).stream()
                .map(v -> VisaExpiringResponse.builder()
                        .visaId(v.getId()).caseNo(v.getCaseNo()).memberName(v.getMemberName()).clientName(v.getClientName())
                        .passportNumber(v.getPassportNumber()).country(v.getCountry()).visaType(v.getVisaType())
                        .expiryDate(v.getExpiryDate()).daysLeft(ChronoUnit.DAYS.between(today, v.getExpiryDate()))
                        .build())
                .toList();
    }

    /** Open follow-ups, the soonest due first (undated ones last, oldest first). */
    @Transactional(readOnly = true)
    public List<VisaFollowUpResponse> open() {
        List<VisaFollowUp> open = followUpRepository.findByStatusOrderByCreatedAtAsc(FollowUpStatus.OPEN);
        if (open.isEmpty()) {
            return List.of();
        }
        String agentId = agentScope();
        Map<String, Visa> visas = visaRepository.findAllById(open.stream().map(VisaFollowUp::getVisaId).distinct().toList()).stream()
                .filter(v -> agentId == null || agentId.equals(v.getAgentId()))
                .collect(Collectors.toMap(Visa::getId, Function.identity()));
        return open.stream().filter(f -> visas.containsKey(f.getVisaId()))
                .sorted(Comparator.comparing(VisaFollowUp::getDueDate, Comparator.nullsLast(Comparator.naturalOrder())))
                .map(f -> view(f, visas.get(f.getVisaId())))
                .toList();
    }

    /** The client was told: records who and when, and what they asked for as an open follow-up (one open per case). */
    @Transactional
    public VisaFollowUpResponse inform(String visaId, VisaFollowUpRequest request) {
        Visa visa = visaService.findAccessibleVisa(visaId);
        if (visa.getExpiryDate() == null) {
            throw new IllegalArgumentException("Enter the visa's expiry date first");
        }
        if (request.getDueDate() != null && request.getDueDate().isBefore(FinancialYear.dateOf(clock.instant()))) {
            throw new FieldValidationException("dueDate", "The follow-up date can't be in the past");
        }
        visaRepository.findByIdForUpdate(visaId);
        if (followUpRepository.existsByVisaIdAndStatus(visaId, FollowUpStatus.OPEN)) {
            throw new BookingConflictException("VISA_FOLLOW_UP_OPEN", "This case already has an open follow-up - mark it accomplished first", Map.of());
        }
        AuthorResolver.AuthorInfo by = authorResolver.resolveCurrentAuthor();
        String note = request.getNote() == null || request.getNote().isBlank() ? null : request.getNote().trim();
        VisaFollowUp f = followUpRepository.save(VisaFollowUp.builder()
                .id(UniqueIdResolver.resolve(followUpRepository::existsById)).visaId(visaId).visaExpiry(visa.getExpiryDate()).outcome(request.getOutcome())
                .note(note).dueDate(request.getDueDate()).status(FollowUpStatus.OPEN)
                .createdBy(by.id()).createdByName(by.name()).createdAt(LocalDateTime.now())
                .build());
        auditService.recordUpdate(AuditEntityType.VISA, visaId, label(visa),
                List.of(AuditChange.builder().field("Client informed of visa expiry").newValue(LABEL.get(request.getOutcome())).build()));
        log.info("Visa follow-up opened: visaId={}, outcome={}", visaId, request.getOutcome());
        return view(f, visa);
    }

    @Transactional
    public VisaFollowUpResponse accomplish(String visaId, String followUpId) {
        Visa visa = visaService.findAccessibleVisa(visaId);
        VisaFollowUp f = followUpRepository.findByIdAndVisaId(followUpId, visaId)
                .orElseThrow(() -> new NotFoundException("Follow-up not found: " + followUpId));
        if (f.getStatus() == FollowUpStatus.DONE) {
            throw new BookingConflictException("VISA_FOLLOW_UP_DONE", "This follow-up is already accomplished", Map.of());
        }
        AuthorResolver.AuthorInfo by = authorResolver.resolveCurrentAuthor();
        f.setStatus(FollowUpStatus.DONE);
        f.setDoneBy(by.id());
        f.setDoneByName(by.name());
        f.setDoneAt(LocalDateTime.now());
        followUpRepository.save(f);
        auditService.recordUpdate(AuditEntityType.VISA, visaId, label(visa),
                List.of(AuditChange.builder().field("Visa follow-up accomplished").newValue(LABEL.get(f.getOutcome())).build()));
        log.info("Visa follow-up accomplished: visaId={}, followUpId={}", visaId, followUpId);
        return view(f, visa);
    }

    private static final Map<VisaFollowUpOutcome, String> LABEL = Map.of(
            VisaFollowUpOutcome.EXTENSION, "Extension", VisaFollowUpOutcome.VISA_CHANGE, "Visa change",
            VisaFollowUpOutcome.COUNTRY_EXIT, "Country exit");

    private static String agentScope() {
        CustomUserPrincipal p = SecurityContextUtil.getCurrentUserOrThrow();
        return p.isAgent() ? p.userId() : null;
    }

    private static String label(Visa v) {
        return v.getClientName() + " / " + v.getCountry();
    }

    private static VisaFollowUpResponse view(VisaFollowUp f, Visa v) {
        return VisaFollowUpResponse.builder()
                .id(f.getId()).visaId(v.getId()).caseNo(v.getCaseNo()).memberName(v.getMemberName()).clientName(v.getClientName())
                .passportNumber(v.getPassportNumber()).country(v.getCountry()).visaType(v.getVisaType()).expiryDate(v.getExpiryDate())
                .outcome(f.getOutcome()).note(f.getNote()).dueDate(f.getDueDate()).status(f.getStatus())
                .createdByName(f.getCreatedByName()).createdAt(f.getCreatedAt()).doneByName(f.getDoneByName()).doneAt(f.getDoneAt())
                .build();
    }
}
