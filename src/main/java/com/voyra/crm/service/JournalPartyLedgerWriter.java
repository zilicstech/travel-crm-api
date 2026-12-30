package com.voyra.crm.service;

import com.voyra.crm.entity.Client;
import com.voyra.crm.entity.CustomerLedgerEntry;
import com.voyra.crm.entity.JournalEntry;
import com.voyra.crm.entity.JournalLine;
import com.voyra.crm.entity.LedgerAccount;
import com.voyra.crm.entity.SupplierLedgerEntry;
import com.voyra.crm.entity.Vendor;
import com.voyra.crm.enums.ControlAccountOf;
import com.voyra.crm.enums.LedgerEntryType;
import com.voyra.crm.enums.LedgerSourceType;
import com.voyra.crm.enums.SupplierLedgerEntryType;
import com.voyra.crm.enums.SupplierLedgerSourceType;
import com.voyra.crm.repository.ClientRepository;
import com.voyra.crm.repository.CustomerLedgerEntryRepository;
import com.voyra.crm.repository.SupplierLedgerEntryRepository;
import com.voyra.crm.repository.VendorRepository;
import com.voyra.crm.security.SecurityContextUtil;
import com.voyra.crm.util.UniqueIdResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * A manual journal (JV) on a client or supplier control account shows in that party's ledger with its narration, as a
 * JV does in Tally (client request 2026-12-30). One party row per control line, keyed by the journal line, in the same
 * transaction as the journal, so the control account and the party ledger stay equal. Rule 1.3.3 is relaxed for these
 * (docs/REMEDIATION_PLAN.md Appendix B).
 */
@Component
@RequiredArgsConstructor
public class JournalPartyLedgerWriter {

    public static final String CLIENT = "CLIENT";
    public static final String VENDOR = "VENDOR";
    private static final Set<ControlAccountOf> SUPPLIER_SIDE = Set.of(ControlAccountOf.ACCOUNTS_PAYABLE, ControlAccountOf.SUPPLIER_ADVANCES);

    private final CustomerLedgerEntryRepository customerLedger;
    private final SupplierLedgerEntryRepository supplierLedger;
    private final ClientRepository clientRepository;
    private final VendorRepository vendorRepository;

    /** The party a control account takes: VENDOR for the supplier accounts, CLIENT for the rest. */
    public static String partyTypeOf(LedgerAccount account) {
        return SUPPLIER_SIDE.contains(account.getControlOf()) ? VENDOR : CLIENT;
    }

    /** A typed JV line: a control account needs a live party of its kind, any other account takes none. */
    public void check(LedgerAccount account, String partyType, String partyId) {
        boolean blank = partyId == null || partyId.isBlank();
        if (!Boolean.TRUE.equals(account.getIsControl())) {
            if (!blank || partyType != null && !partyType.isBlank()) {
                throw new IllegalArgumentException("Only a client or supplier account takes a party - "
                        + account.getCode() + " " + account.getName() + " does not");
            }
            return;
        }
        String wanted = partyTypeOf(account);
        boolean client = CLIENT.equals(wanted);
        if (blank || !wanted.equals(partyType)) {
            throw new IllegalArgumentException("Pick the " + (client ? "client" : "supplier") + " for " + account.getName());
        }
        boolean live = client
                ? clientRepository.findById(partyId).map(Client::getIsActive).filter(Boolean.TRUE::equals).isPresent()
                : vendorRepository.findById(partyId).map(Vendor::getIsActive).filter(Boolean.TRUE::equals).isPresent();
        if (!live) {
            throw new IllegalArgumentException("That " + (client ? "client" : "supplier") + " no longer exists or is inactive");
        }
    }

    /** Party id to its name for the lines that name one, in two reads (clients, suppliers). */
    public Map<String, String> names(Collection<JournalLine> lines) {
        Map<String, String> names = new HashMap<>();
        List<String> clients = lines.stream().filter(l -> CLIENT.equals(l.getPartyType()) && l.getPartyId() != null).map(JournalLine::getPartyId).distinct().toList();
        List<String> vendors = lines.stream().filter(l -> VENDOR.equals(l.getPartyType()) && l.getPartyId() != null).map(JournalLine::getPartyId).distinct().toList();
        if (!clients.isEmpty()) {
            clientRepository.findAllById(clients).forEach(c -> names.put(c.getId(), c.getName()));
        }
        if (!vendors.isEmpty()) {
            vendorRepository.findAllById(vendors).forEach(v -> names.put(v.getId(), v.getName()));
        }
        return names;
    }

    /** One party row per line that names a party; the debit and credit follow the line. */
    public void write(JournalEntry entry, List<JournalLine> lines) {
        String userId = SecurityContextUtil.getCurrentUserOrThrow().userId();
        for (JournalLine l : lines) {
            if (l.getPartyId() == null) {
                continue;
            }
            String narration = l.getNarration() != null && !l.getNarration().isBlank() ? l.getNarration() : entry.getNarration();
            if (VENDOR.equals(l.getPartyType())) {
                supplierLedger.save(SupplierLedgerEntry.builder()
                        .id(UniqueIdResolver.resolve(supplierLedger::existsById))
                        .vendorId(l.getPartyId()).entryDate(entry.getEntryDate())
                        .entryType(SupplierLedgerEntryType.JOURNAL).sourceType(SupplierLedgerSourceType.JOURNAL)
                        .sourceId(l.getId()).documentNumber(entry.getEntryNumber()).narration(narration)
                        .bookingId(entry.getBookingId()).currencyCode(l.getCurrencyCode()).fxRateToInr(l.getFxRateToInr())
                        .debitAmount(l.getDebitAmount()).creditAmount(l.getCreditAmount())
                        .debitAmountInr(l.getDebitAmountInr()).creditAmountInr(l.getCreditAmountInr())
                        .createdAt(LocalDateTime.now()).createdBy(userId)
                        .build());
            } else {
                customerLedger.save(CustomerLedgerEntry.builder()
                        .id(UniqueIdResolver.resolve(customerLedger::existsById))
                        .clientId(l.getPartyId()).entryDate(entry.getEntryDate())
                        .entryType(LedgerEntryType.JOURNAL).sourceType(LedgerSourceType.JOURNAL)
                        .sourceId(l.getId()).documentNumber(entry.getEntryNumber()).narration(narration)
                        .bookingId(entry.getBookingId()).currencyCode(l.getCurrencyCode()).fxRateToInr(l.getFxRateToInr())
                        .debitAmount(l.getDebitAmount()).creditAmount(l.getCreditAmount())
                        .debitAmountInr(l.getDebitAmountInr()).creditAmountInr(l.getCreditAmountInr())
                        .createdAt(LocalDateTime.now()).createdBy(userId)
                        .build());
            }
        }
    }

    /** Removes the party rows of these journal lines (an edited JV rewrites them). */
    public void delete(Collection<String> lineIds) {
        customerLedger.deleteBySourceTypeAndSourceIdIn(LedgerSourceType.JOURNAL, lineIds);
        supplierLedger.deleteBySourceTypeAndSourceIdIn(SupplierLedgerSourceType.JOURNAL, lineIds);
    }
}
