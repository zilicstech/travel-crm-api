package com.voyra.crm.service;

import com.voyra.crm.enums.ReceiptDirection;

import com.voyra.crm.dto.ControlAccountReconciliationRowResponse;
import com.voyra.crm.entity.CustomerLedgerEntry;
import com.voyra.crm.entity.JournalLine;
import com.voyra.crm.entity.LedgerAccount;
import com.voyra.crm.entity.PaymentReceipt;
import com.voyra.crm.entity.SupplierLedgerEntry;
import com.voyra.crm.entity.SupplierPayment;
import com.voyra.crm.enums.LedgerAccountType;
import com.voyra.crm.enums.SupplierLedgerEntryType;
import com.voyra.crm.enums.SystemAccount;
import com.voyra.crm.repository.CustomerLedgerEntryRepository;
import com.voyra.crm.repository.JournalLineRepository;
import com.voyra.crm.repository.LedgerAccountRepository;
import com.voyra.crm.repository.PaymentReceiptRepository;
import com.voyra.crm.repository.SupplierLedgerEntryRepository;
import com.voyra.crm.repository.SupplierPaymentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

/**
 * Rule 1.7.1/1.7.2 - the entire risk mitigation for adding a general ledger to a system that
 * already holds live money. Every GL balance here will legitimately read zero until the
 * posting-rule-table events are wired into the existing services; this computation is still
 * written correctly now so it is immediately meaningful the moment the first posting site lands,
 * per the standing Rule 10.1 dual-run gate (no GL-derived statement is shown to a user until this
 * endpoint reports zero variance across a full financial period).
 */
@Service
@RequiredArgsConstructor
public class ControlAccountReconciliationService {

    private final LedgerAccountRepository ledgerAccountRepository;
    private final JournalLineRepository journalLineRepository;
    private final CustomerLedgerEntryRepository customerLedgerEntryRepository;
    private final SupplierLedgerEntryRepository supplierLedgerEntryRepository;
    private final PaymentReceiptRepository paymentReceiptRepository;
    private final SupplierPaymentRepository supplierPaymentRepository;

    @Transactional(readOnly = true)
    public List<ControlAccountReconciliationRowResponse> reconcile() {
        return List.of(
                row(SystemAccount.ACCOUNTS_RECEIVABLE, this::accountsReceivableSubsidiaryTotal),
                row(SystemAccount.ACCOUNTS_PAYABLE, this::accountsPayableSubsidiaryTotal),
                row(SystemAccount.CLIENT_ADVANCES_HELD, this::clientAdvancesHeldSubsidiaryTotal),
                row(SystemAccount.SUPPLIER_ADVANCES, this::supplierAdvancesSubsidiaryTotal)
        );
    }

    private ControlAccountReconciliationRowResponse row(SystemAccount account, java.util.function.Supplier<BigDecimal> subsidiary) {
        Optional<LedgerAccount> ledgerAccount = ledgerAccountRepository.findByCode(account.code());
        BigDecimal glBalance = ledgerAccount.map(this::glBalance).orElse(BigDecimal.ZERO);
        BigDecimal subsidiaryTotal = subsidiary.get();
        return ControlAccountReconciliationRowResponse.builder()
                .accountCode(account.code())
                .accountName(account.accountName())
                .glBalanceInr(glBalance)
                .subsidiaryTotalInr(subsidiaryTotal)
                .varianceInr(glBalance.subtract(subsidiaryTotal))
                .build();
    }

    /** ASSET-type control: balance = debit - credit. LIABILITY-type control: balance = credit - debit. */
    private BigDecimal glBalance(LedgerAccount account) {
        List<JournalLine> lines = journalLineRepository.findByAccountCode(account.getCode());
        BigDecimal debit = lines.stream().map(JournalLine::getDebitAmountInr).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal credit = lines.stream().map(JournalLine::getCreditAmountInr).reduce(BigDecimal.ZERO, BigDecimal::add);
        return account.getAccountType() == LedgerAccountType.ASSET ? debit.subtract(credit) : credit.subtract(debit);
    }

    /**
     * Mirrors InvoiceDocumentService#postInvoiceRaised's own comment: SUM(debit_inr - credit_inr) == SUM(balance_due_inr) across every client.
     * The customer ledger is the client's statement, so it credits a deposit (money held on account) the day it arrives,
     * while the GL holds that money in 2110 until it is applied to an invoice. Adding back what is still held puts
     * both on the same footing - otherwise 1200 disagrees with the subsidiary by exactly the wallet balance, the same
     * reason the payables row below leaves advances out.
     */
    private BigDecimal accountsReceivableSubsidiaryTotal() {
        return customerLedgerEntryRepository.findAll().stream()
                .map(e -> e.getDebitAmountInr().subtract(e.getCreditAmountInr()))
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .add(heldAdvancePool())
                // the client's ledger also carries the JVs on 2110 and 2120, which are not receivables
                .subtract(journalNet(SystemAccount.CLIENT_ADVANCES_HELD))
                .subtract(journalNet(SystemAccount.UNEARNED_TOUR_REVENUE));
    }

    /**
     * Mirrors SupplierLedgerEntry's own sign convention javadoc: CREDIT raises payable, DEBIT
     * lowers it. Excludes ADVANCE_PAID: an advance is a prepayment asset against account 1300,
     * not a bill liability against 2200, even though {@code SupplierLedgerService} posts it to
     * the same per-vendor ledger for the unified-balance view. Without this exclusion, every
     * advance bleeds into this total (it is already counted correctly, on its own, by
     * {@link #supplierAdvancesSubsidiaryTotal}), understating what the agency actually owes its
     * suppliers on open bills and permanently preventing account 2200 from reconciling to zero
     * variance - caught by posting a live advance payment against a real tenant and watching the
     * control-account reconciliation move by the advance amount.
     */
    private BigDecimal accountsPayableSubsidiaryTotal() {
        BigDecimal ledger = supplierLedgerEntryRepository.findAll().stream()
                .filter((SupplierLedgerEntry e) -> e.getEntryType() != SupplierLedgerEntryType.ADVANCE_PAID)
                .map((SupplierLedgerEntry e) -> e.getCreditAmountInr().subtract(e.getDebitAmountInr()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        // An advance applied to a bill has no ledger row (the vendor's net is unchanged), but it clears the bill's payable
        // in the GL (Dr 2200 / Cr 1300) - the same applied total the advances row takes off its pool.
        BigDecimal applied = supplierPaymentRepository.findAll().stream()
                .filter((SupplierPayment p) -> Boolean.TRUE.equals(p.getAppliedFromAdvance()) && isLive(p))
                .map(SupplierPayment::getAmountInr)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        // the supplier's ledger also carries the JVs on 1300, which are advances, not bills
        return ledger.subtract(applied).add(journalNet(SystemAccount.SUPPLIER_ADVANCES));
    }

    /** 2110 is the held pool less what JVs took off it for a client (a debit there lowers what is held). */
    private BigDecimal clientAdvancesHeldSubsidiaryTotal() {
        return heldAdvancePool().subtract(journalNet(SystemAccount.CLIENT_ADVANCES_HELD));
    }

    /** The customer wallet, globally: cash held with no invoice against it, minus what has already been drawn down - same shape as the supplier-side advance pool. */
    private BigDecimal heldAdvancePool() {
        BigDecimal deposited = paymentReceiptRepository.findAll().stream()
                .filter((PaymentReceipt r) -> Boolean.TRUE.equals(r.getIsAdvance()) && r.getInvoiceId() == null && isLive(r))
                // A refund paid out of a held advance (no invoice) draws the pool down, it is not a deposit.
                .map((PaymentReceipt r) -> r.getDirection() == ReceiptDirection.REFUND ? r.getAmountInr().negate() : r.getAmountInr())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal applied = paymentReceiptRepository.findAll().stream()
                .filter((PaymentReceipt r) -> Boolean.TRUE.equals(r.getAppliedFromAdvance()) && isLive(r))
                .map(PaymentReceipt::getAmountInr)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return deposited.subtract(applied);
    }

    /** Mirrors SupplierPaymentService#applyAdvance's own "remaining pool" computation, done globally instead of per vendor. */
    private BigDecimal supplierAdvancesSubsidiaryTotal() {
        BigDecimal paid = supplierPaymentRepository.findAll().stream()
                .filter((SupplierPayment p) -> Boolean.TRUE.equals(p.getIsAdvance()) && isLive(p))
                .map(SupplierPayment::getAmountInr)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal applied = supplierPaymentRepository.findAll().stream()
                .filter((SupplierPayment p) -> Boolean.TRUE.equals(p.getAppliedFromAdvance()) && isLive(p))
                .map(SupplierPayment::getAmountInr)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return paid.subtract(applied).add(journalNet(SystemAccount.SUPPLIER_ADVANCES));
    }

    /**
     * Debit less credit of the manual journal lines on this control account that wrote a client or supplier ledger row
     * (JournalPartyLedgerWriter keys those rows by journal line), so a JV moves the pool and the GL alike.
     */
    private BigDecimal journalNet(SystemAccount account) {
        java.util.Set<String> partyLines = new java.util.HashSet<>();
        customerLedgerEntryRepository.findBySourceType(com.voyra.crm.enums.LedgerSourceType.JOURNAL).forEach(e -> partyLines.add(e.getSourceId()));
        supplierLedgerEntryRepository.findBySourceType(com.voyra.crm.enums.SupplierLedgerSourceType.JOURNAL).forEach(e -> partyLines.add(e.getSourceId()));
        if (partyLines.isEmpty()) {
            return BigDecimal.ZERO;
        }
        return journalLineRepository.findByAccountCode(account.code()).stream()
                .filter(l -> partyLines.contains(l.getId()))
                .map(l -> l.getDebitAmountInr().subtract(l.getCreditAmountInr()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** A reversed row and the negative row reversing it cancel out, so a pool counts neither - counting only the reversal subtracts it twice. */
    private static boolean isLive(PaymentReceipt r) {
        return r.getReversedAt() == null && r.getReversesReceiptId() == null;
    }

    private static boolean isLive(SupplierPayment p) {
        return p.getReversedAt() == null && p.getReversesPaymentId() == null;
    }
}
