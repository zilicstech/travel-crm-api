package com.voyra.crm.service;

import com.voyra.crm.dto.JournalEntryResponse;
import com.voyra.crm.dto.JournalLineResponse;
import com.voyra.crm.dto.JournalPostRequest;
import com.voyra.crm.entity.JournalEntry;
import com.voyra.crm.entity.JournalLine;
import com.voyra.crm.entity.LedgerAccount;
import com.voyra.crm.enums.AuditEntityType;
import com.voyra.crm.enums.DocumentKind;
import com.voyra.crm.enums.JournalPurpose;
import com.voyra.crm.enums.JournalSourceType;
import com.voyra.crm.enums.JournalStatus;
import com.voyra.crm.models.JournalLinePosting;
import com.voyra.crm.models.JournalPosting;
import com.voyra.crm.repository.JournalEntryRepository;
import com.voyra.crm.repository.JournalLineRepository;
import com.voyra.crm.repository.LedgerAccountRepository;
import com.voyra.crm.security.SecurityContextUtil;
import com.voyra.crm.util.FinancialYear;
import com.voyra.crm.util.UniqueIdResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * The single writer of {@code journal_entry}/{@code journal_line} - ACCOUNTING_EXPANSION_ARCHITECTURE.md
 * §1.6. Meant to be called from INSIDE the same transaction as the business operation that caused
 * the posting (Rule 1.8.1): a caller such as {@code InvoiceDocumentService#issue} already runs in
 * one {@code @Transactional} method and calls {@code journalService.post(...)} immediately beside
 * its existing subsidiary-ledger write - this method intentionally carries no propagation override,
 * so Spring's default (REQUIRED) joins that transaction rather than opening a new one. NEVER call
 * this from an event listener, {@code @Async}, or anything deferred (Rule 1.8.2) - a deferred
 * write turns a business-operation rollback into a silent divergence between the documents and the
 * ledger, the worst failure mode this subsystem can have.
 *
 * <p>Append-only. There is no update path and no delete path here, in any repository, or in any
 * controller (Rule 1.6.2) - a correction is {@link #reverse}, which posts a NEW balanced entry
 * with every line's debit and credit swapped and marks the original {@link JournalStatus#REVERSED}.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class JournalService {

    private final JournalEntryRepository journalEntryRepository;
    private final JournalLineRepository journalLineRepository;
    private final LedgerAccountRepository ledgerAccountRepository;
    private final DocumentNumberService documentNumberService;
    private final AuditService auditService;
    private final BaseCurrency baseCurrency;
    private final JournalPartyLedgerWriter partyLedgerWriter;

    @Transactional
    public JournalEntry post(JournalPosting posting) {
        List<JournalLine> lines = buildLines(posting);
        BigDecimal totalInr = lines.stream().map(JournalLine::getDebitAmountInr).reduce(BigDecimal.ZERO, BigDecimal::add);
        String entryId = UniqueIdResolver.resolve(journalEntryRepository::existsById);
        String entryNumber = documentNumberService.next(DocumentKind.JOURNAL, posting.entryDate());

        JournalEntry entry = JournalEntry.builder()
                .id(entryId)
                .entryNumber(entryNumber)
                .entryDate(posting.entryDate())
                .financialYear(FinancialYear.of(posting.entryDate()))
                .sourceType(posting.sourceType())
                .sourceId(posting.sourceId())
                .purpose(posting.purpose())
                .narration(posting.narration())
                .bookingId(posting.bookingId())
                .branchId(posting.branchId())
                .status(JournalStatus.POSTED)
                .createdAt(LocalDateTime.now())
                .createdBy(currentUserId())
                .build();

        for (JournalLine line : lines) {
            line.setJournalEntryId(entryId);
        }

        // Idempotency (Rule 1.6.3) is the unique index uq_journal_entry_source - no in-code
        // existence pre-check, matching V21's convention for customer_ledger_entry.
        journalEntryRepository.save(entry);
        journalLineRepository.saveAll(lines);

        if (posting.sourceType() == JournalSourceType.MANUAL) {
            partyLedgerWriter.write(entry, lines);
            auditService.recordCreate(AuditEntityType.JOURNAL_ENTRY, entry.getId(), entry.getEntryNumber());
        }
        log.info("Journal entry posted: id={}, number={}, purpose={}, total={}",
                entry.getId(), entry.getEntryNumber(), posting.purpose(), totalInr);
        return entry;
    }

    /** The posting's lines, checked: two or more, one-sided, known accounts, the control rule, balanced to the paisa. */
    private List<JournalLine> buildLines(JournalPosting posting) {
        if (posting.lines() == null || posting.lines().size() < 2) {
            throw new IllegalArgumentException("A journal entry needs at least two lines");
        }

        BigDecimal totalDebitInr = BigDecimal.ZERO;
        BigDecimal totalCreditInr = BigDecimal.ZERO;
        List<JournalLine> lines = new ArrayList<>();
        int lineNo = 1;
        for (JournalLinePosting lp : posting.lines()) {
            BigDecimal debit = nz(lp.debitAmount());
            BigDecimal credit = nz(lp.creditAmount());
            if (debit.compareTo(BigDecimal.ZERO) > 0 && credit.compareTo(BigDecimal.ZERO) > 0) {
                throw new IllegalArgumentException("Journal line " + lineNo + " carries both a debit and a credit - a line must be one or the other");
            }
            if (debit.compareTo(BigDecimal.ZERO) == 0 && credit.compareTo(BigDecimal.ZERO) == 0) {
                throw new IllegalArgumentException("Journal line " + lineNo + " carries neither a debit nor a credit");
            }

            LedgerAccount account = ledgerAccountRepository.findByCode(lp.accountCode())
                    .orElseThrow(() -> new IllegalArgumentException("Unknown ledger account code: " + lp.accountCode()));
            // Rule 1.3.3, relaxed 2026-12-30 (Appendix B): a MANUAL entry may hit a control account only when it names
            // the client or supplier, whose ledger gets the same row (JournalPartyLedgerWriter); postManual checks the
            // party, and a reversal carries the original's.
            if (Boolean.TRUE.equals(account.getIsControl()) && posting.sourceType() == JournalSourceType.MANUAL
                    && (lp.partyId() == null || !JournalPartyLedgerWriter.partyTypeOf(account).equals(lp.partyType()))) {
                throw new IllegalArgumentException(
                        "Account " + lp.accountCode() + " (" + account.getName() + ") is a control account "
                                + "and needs its client or supplier on a manual journal entry");
            }

            BigDecimal fxRate = lp.fxRateToInr() != null ? lp.fxRateToInr() : BigDecimal.ONE;
            BigDecimal debitInr = debit.multiply(fxRate).setScale(2, RoundingMode.HALF_UP);
            BigDecimal creditInr = credit.multiply(fxRate).setScale(2, RoundingMode.HALF_UP);
            totalDebitInr = totalDebitInr.add(debitInr);
            totalCreditInr = totalCreditInr.add(creditInr);

            lines.add(JournalLine.builder()
                    .id(UniqueIdResolver.resolve(journalLineRepository::existsById))
                    .lineNo(lineNo++)
                    .accountCode(lp.accountCode())
                    .partyType(lp.partyType())
                    .partyId(lp.partyId())
                    .currencyCode(lp.currencyCode() != null ? lp.currencyCode() : baseCurrency.code())
                    .fxRateToInr(fxRate)
                    .debitAmount(debit)
                    .creditAmount(credit)
                    .debitAmountInr(debitInr)
                    .creditAmountInr(creditInr)
                    .narration(lp.narration())
                    .build());
        }

        // Rule 1.6.1 - no tolerance. A cross-row sum cannot be a SQL CHECK constraint, so this
        // assertion (plus the nightly LedgerIntegrityJob) is the entire guarantee.
        if (totalDebitInr.compareTo(totalCreditInr) != 0) {
            throw new IllegalStateException(
                    "Journal entry does not balance: debits " + totalDebitInr + " vs credits " + totalCreditInr);
        }
        return lines;
    }

    @Transactional
    public JournalEntry reverse(String entryId, String reason) {
        JournalEntry original = journalEntryRepository.findById(entryId)
                .orElseThrow(() -> new IllegalArgumentException("Journal entry not found: " + entryId));
        if (original.getStatus() == JournalStatus.REVERSED) {
            throw new IllegalStateException("This entry has already been reversed");
        }

        List<JournalLine> originalLines = journalLineRepository.findByJournalEntryIdOrderByLineNo(entryId);
        List<JournalLinePosting> reversedLines = originalLines.stream()
                .map(l -> new JournalLinePosting(l.getAccountCode(), l.getPartyType(), l.getPartyId(),
                        l.getCurrencyCode(), l.getFxRateToInr(), l.getCreditAmount(), l.getDebitAmount(), l.getNarration()))
                .toList();

        JournalPosting reversal = new JournalPosting(
                java.time.LocalDate.now(), original.getSourceType(), null, original.getPurpose(),
                "Reversal of " + original.getEntryNumber() + (reason != null && !reason.isBlank() ? " - " + reason : ""),
                original.getBookingId(), original.getBranchId(), reversedLines);

        JournalEntry reversalEntry = postReversal(reversal, entryId);

        original.setStatus(JournalStatus.REVERSED);
        journalEntryRepository.save(original);

        auditService.recordUpdate(AuditEntityType.JOURNAL_ENTRY, original.getId(), original.getEntryNumber(), List.of());
        log.info("Journal entry reversed: originalId={}, reversalId={}", entryId, reversalEntry.getId());
        return reversalEntry;
    }

    /**
     * The HTTP reverse endpoint: only a MANUAL journal. A system journal is reversed by its own
     * business flow (cancelling the invoice, reversing the receipt...), which also updates the
     * document and its sub-ledger - reversing just the journal would leave them out of step.
     */
    @Transactional
    public JournalEntry reverseManual(String entryId, String reason) {
        JournalEntry original = journalEntryRepository.findByIdForUpdate(entryId)
                .orElseThrow(() -> new IllegalArgumentException("Journal entry not found: " + entryId));
        if (reason != null && reason.length() > 150) {
            throw new IllegalArgumentException("Keep the reason to 150 characters or fewer");
        }
        if (original.getSourceType() != JournalSourceType.MANUAL) {
            throw new IllegalStateException("Only a manual journal can be reversed here - this one was posted by "
                    + "the system and is reversed by cancelling or reversing the document that posted it");
        }
        return reverse(entryId, reason);
    }

    /**
     * Identical to {@link #post} except it stamps {@code reverses_entry_id} and skips the
     * MANUAL-only idempotency source id (a reversal always carries {@code source_id = null},
     * since it is not itself the direct product of a re-postable business event).
     */
    private JournalEntry postReversal(JournalPosting posting, String reversesEntryId) {
        JournalEntry entry = post(posting);
        entry.setReversesEntryId(reversesEntryId);
        journalEntryRepository.save(entry);
        return entry;
    }

    /** The manual-journal HTTP endpoint's entry point - converts the validated request DTO into the internal posting model and reports back. */
    @Transactional
    public JournalEntryResponse postManual(JournalPostRequest request) {
        return toResponse(post(manualPosting(request)));
    }

    /**
     * Edits a manual journal in place (owner ruling 2026-12-30, Appendix B): MANUAL, POSTED and not a reversal, in its
     * own financial year, under a row lock. It keeps its id and number; its lines and party ledger rows are replaced and
     * History records the old and new date, narration and lines.
     */
    @Transactional
    public JournalEntryResponse editManual(String id, JournalPostRequest request) {
        JournalEntry entry = journalEntryRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new IllegalArgumentException("Journal entry not found: " + id));
        if (entry.getSourceType() != JournalSourceType.MANUAL || entry.getStatus() != JournalStatus.POSTED || entry.getReversesEntryId() != null) {
            throw new com.voyra.crm.exception.BookingConflictException("JOURNAL_NOT_EDITABLE",
                    "Only a manual journal that is not reversed can be edited - change a system journal through its document", Map.of());
        }
        JournalPosting posting = manualPosting(request);
        if (!FinancialYear.of(posting.entryDate()).equals(entry.getFinancialYear())) {
            throw new IllegalArgumentException("A journal stays in its financial year (" + entry.getFinancialYear()
                    + ") - reverse it and post a new one instead");
        }
        List<JournalLine> lines = buildLines(posting);
        List<JournalLine> old = journalLineRepository.findByJournalEntryIdOrderByLineNo(id);
        List<com.voyra.crm.dto.AuditChange> changes = new ArrayList<>();
        change(changes, "entryDate", entry.getEntryDate(), posting.entryDate());
        change(changes, "narration", entry.getNarration(), posting.narration());
        List<JournalLine> both = new ArrayList<>(old);
        both.addAll(lines);
        Map<String, String> parties = partyLedgerWriter.names(both);
        change(changes, "lines", summary(old, parties), summary(lines, parties));

        partyLedgerWriter.delete(old.stream().map(JournalLine::getId).toList());
        journalLineRepository.deleteAllInBatch(old);
        lines.forEach(l -> l.setJournalEntryId(id));
        entry.setEntryDate(posting.entryDate());
        entry.setNarration(posting.narration());
        entry.setBookingId(posting.bookingId());
        entry.setBranchId(posting.branchId());
        journalEntryRepository.save(entry);
        journalLineRepository.saveAll(lines);
        partyLedgerWriter.write(entry, lines);
        auditService.recordUpdate(AuditEntityType.JOURNAL_ENTRY, id, entry.getEntryNumber(), changes);
        log.info("Manual journal edited: id={}, number={}", id, entry.getEntryNumber());
        return toResponse(entry, lines, parties);
    }

    private static void change(List<com.voyra.crm.dto.AuditChange> changes, String field, Object before, Object after) {
        if (!java.util.Objects.equals(before, after)) {
            changes.add(new com.voyra.crm.dto.AuditChange(field, String.valueOf(before), String.valueOf(after)));
        }
    }

    /** "Dr 1200 Accounts Receivable (Asha) 500.00 - goodwill; Cr 4100 Commission 500.00" - the lines as History shows
     *  them, party and line note included so an edit of either alone is recorded. */
    private String summary(List<JournalLine> lines, Map<String, String> parties) {
        return lines.stream().map(l -> {
            boolean debit = l.getDebitAmountInr().signum() > 0;
            String name = ledgerAccountRepository.findByCode(l.getAccountCode()).map(LedgerAccount::getName).orElse("");
            return (debit ? "Dr " : "Cr ") + l.getAccountCode() + " " + name
                    + (l.getPartyId() == null ? "" : " (" + parties.getOrDefault(l.getPartyId(), l.getPartyId()) + ")") + " "
                    + (debit ? l.getDebitAmountInr() : l.getCreditAmountInr()).setScale(2, RoundingMode.HALF_UP).toPlainString()
                    + (l.getNarration() == null || l.getNarration().isBlank() ? "" : " - " + l.getNarration().trim());
        }).collect(Collectors.joining("; "));
    }

    /** A typed manual journal checked and turned into a posting: always MANUAL / MANUAL_ENTRY, no negatives, parties per account. */
    private JournalPosting manualPosting(JournalPostRequest request) {
        // A manual entry is always MANUAL / MANUAL_ENTRY: a caller-chosen source type would skip
        // the control-account guard in post() and pass the entry off as a system document.
        if (request.getSourceType() != null && request.getSourceType() != JournalSourceType.MANUAL
                || request.getPurpose() != null && request.getPurpose() != JournalPurpose.MANUAL_ENTRY) {
            throw new IllegalArgumentException("A journal posted here is always a manual entry - "
                    + "the source type must be MANUAL and the purpose MANUAL_ENTRY");
        }
        for (var l : request.getLines()) {
            if (nz(l.getDebitAmount()).signum() < 0 || nz(l.getCreditAmount()).signum() < 0) {
                throw new IllegalArgumentException("A journal line cannot carry a negative amount - "
                        + "put the amount on the other side instead");
            }
            if (l.getFxRateToInr() != null && l.getFxRateToInr().signum() <= 0) {
                throw new IllegalArgumentException("The exchange rate must be greater than zero");
            }
            LedgerAccount account = ledgerAccountRepository.findByCode(l.getAccountCode())
                    .orElseThrow(() -> new IllegalArgumentException("Unknown ledger account code: " + l.getAccountCode()));
            partyLedgerWriter.check(account, l.getPartyType(), l.getPartyId());
        }
        List<JournalLinePosting> lines = request.getLines().stream()
                .map(l -> new JournalLinePosting(l.getAccountCode(), l.getPartyType(), l.getPartyId(),
                        l.getCurrencyCode(),
                        l.getFxRateToInr() != null ? l.getFxRateToInr() : BigDecimal.ONE,
                        nz(l.getDebitAmount()), nz(l.getCreditAmount()), l.getNarration()))
                .toList();
        return new JournalPosting(request.getEntryDate(), JournalSourceType.MANUAL,
                null, JournalPurpose.MANUAL_ENTRY, request.getNarration(),
                request.getBookingId(), request.getBranchId(), lines);
    }

    @Transactional(readOnly = true)
    public JournalEntryResponse get(String id) {
        JournalEntry entry = journalEntryRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Journal entry not found: " + id));
        return toResponse(entry);
    }

    public JournalEntryResponse toResponse(JournalEntry entry) {
        return toResponse(entry, journalLineRepository.findByJournalEntryIdOrderByLineNo(entry.getId()));
    }

    private JournalEntryResponse toResponse(JournalEntry entry, List<JournalLine> entryLines) {
        return toResponse(entry, entryLines, partyLedgerWriter.names(entryLines));
    }

    /** Batch form for the journal register - one line query for every entry, not one per entry. */
    @Transactional(readOnly = true)
    public List<JournalEntryResponse> toResponses(List<JournalEntry> entries) {
        if (entries.isEmpty()) {
            return List.of();
        }
        List<JournalLine> all = journalLineRepository.findByJournalEntryIdIn(entries.stream().map(JournalEntry::getId).toList());
        Map<String, String> parties = partyLedgerWriter.names(all);
        Map<String, List<JournalLine>> linesByEntry = all.stream()
                .sorted(Comparator.comparing(JournalLine::getLineNo))
                .collect(Collectors.groupingBy(JournalLine::getJournalEntryId));
        return entries.stream()
                .map(e -> toResponse(e, linesByEntry.getOrDefault(e.getId(), List.of()), parties))
                .toList();
    }

    private JournalEntryResponse toResponse(JournalEntry entry, List<JournalLine> entryLines, Map<String, String> parties) {
        List<JournalLineResponse> lines = entryLines.stream()
                .map(l -> JournalLineResponse.builder()
                        .id(l.getId()).lineNo(l.getLineNo()).accountCode(l.getAccountCode())
                        .partyType(l.getPartyType()).partyId(l.getPartyId())
                        .partyName(l.getPartyId() == null ? null : parties.get(l.getPartyId()))
                        .currencyCode(l.getCurrencyCode()).fxRateToInr(l.getFxRateToInr())
                        .debitAmount(l.getDebitAmount()).creditAmount(l.getCreditAmount())
                        .debitAmountInr(l.getDebitAmountInr()).creditAmountInr(l.getCreditAmountInr())
                        .narration(l.getNarration())
                        .build())
                .toList();
        return JournalEntryResponse.builder()
                .id(entry.getId()).entryNumber(entry.getEntryNumber()).entryDate(entry.getEntryDate())
                .financialYear(entry.getFinancialYear()).sourceType(entry.getSourceType()).sourceId(entry.getSourceId())
                .purpose(entry.getPurpose()).narration(entry.getNarration()).bookingId(entry.getBookingId())
                .branchId(entry.getBranchId()).status(entry.getStatus()).reversesEntryId(entry.getReversesEntryId())
                .createdAt(entry.getCreatedAt()).createdBy(entry.getCreatedBy())
                .lines(lines)
                .build();
    }

    private static BigDecimal nz(BigDecimal value) {
        return value != null ? value : BigDecimal.ZERO;
    }

    /** Actor recorded on journals posted by scheduled jobs (revenue recognition, forex
     *  revaluation), which run on a thread with no authenticated user. */
    static final String SYSTEM_ACTOR = "SYSTEM";

    private String currentUserId() {
        return SecurityContextUtil.getCurrentUserId().orElse(SYSTEM_ACTOR);
    }
}
