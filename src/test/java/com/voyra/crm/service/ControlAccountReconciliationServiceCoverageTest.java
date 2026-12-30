package com.voyra.crm.service;

import com.voyra.crm.dto.ControlAccountReconciliationRowResponse;
import com.voyra.crm.entity.PaymentReceipt;
import com.voyra.crm.entity.SupplierPayment;
import com.voyra.crm.enums.ReceiptDirection;
import com.voyra.crm.enums.SystemAccount;
import com.voyra.crm.repository.CustomerLedgerEntryRepository;
import com.voyra.crm.repository.JournalLineRepository;
import com.voyra.crm.repository.LedgerAccountRepository;
import com.voyra.crm.repository.PaymentReceiptRepository;
import com.voyra.crm.repository.SupplierLedgerEntryRepository;
import com.voyra.crm.repository.SupplierPaymentRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ControlAccountReconciliationServiceCoverageTest {

    @Mock LedgerAccountRepository ledgerAccountRepository;
    @Mock JournalLineRepository journalLineRepository;
    @Mock CustomerLedgerEntryRepository customerLedgerEntryRepository;
    @Mock SupplierLedgerEntryRepository supplierLedgerEntryRepository;
    @Mock PaymentReceiptRepository paymentReceiptRepository;
    @Mock SupplierPaymentRepository supplierPaymentRepository;
    @InjectMocks ControlAccountReconciliationService service;

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    @Test
    void thePoolsCountOnlyLiveDepositsLessRefundsAndDrawdownsWithAMissingControlAccountReadingZero() {
        when(paymentReceiptRepository.findAll()).thenReturn(List.of(
                PaymentReceipt.builder().isAdvance(true).direction(ReceiptDirection.RECEIPT).amountInr(d("1000")).build(),
                PaymentReceipt.builder().isAdvance(true).direction(ReceiptDirection.REFUND).amountInr(d("200")).build(),
                PaymentReceipt.builder().isAdvance(true).invoiceId("I1").amountInr(d("999")).build(),
                PaymentReceipt.builder().isAdvance(false).amountInr(d("999")).build(),
                PaymentReceipt.builder().isAdvance(true).reversedAt(LocalDateTime.now()).amountInr(d("999")).build(),
                PaymentReceipt.builder().isAdvance(true).reversesReceiptId("R0").amountInr(d("-999")).build(),
                PaymentReceipt.builder().appliedFromAdvance(true).invoiceId("I2").amountInr(d("300")).build(),
                PaymentReceipt.builder().appliedFromAdvance(true).invoiceId("I3").reversedAt(LocalDateTime.now()).amountInr(d("50")).build()));
        when(supplierPaymentRepository.findAll()).thenReturn(List.of(
                SupplierPayment.builder().isAdvance(true).amountInr(d("700")).build(),
                SupplierPayment.builder().isAdvance(true).reversedAt(LocalDateTime.now()).amountInr(d("90")).build(),
                SupplierPayment.builder().appliedFromAdvance(true).amountInr(d("150")).build(),
                SupplierPayment.builder().appliedFromAdvance(true).reversesPaymentId("P0").amountInr(d("-80")).build(),
                SupplierPayment.builder().isAdvance(false).appliedFromAdvance(false).amountInr(d("999")).build()));

        Map<String, ControlAccountReconciliationRowResponse> rows = service.reconcile().stream()
                .collect(Collectors.toMap(ControlAccountReconciliationRowResponse::getAccountCode, r -> r));

        assertThat(rows.get(SystemAccount.CLIENT_ADVANCES_HELD.code()).getSubsidiaryTotalInr()).isEqualByComparingTo("500");
        assertThat(rows.get(SystemAccount.ACCOUNTS_RECEIVABLE.code()).getSubsidiaryTotalInr()).isEqualByComparingTo("500");
        assertThat(rows.get(SystemAccount.ACCOUNTS_PAYABLE.code()).getSubsidiaryTotalInr()).isEqualByComparingTo("-150");
        assertThat(rows.get(SystemAccount.SUPPLIER_ADVANCES.code()).getSubsidiaryTotalInr()).isEqualByComparingTo("550");
        assertThat(rows.get(SystemAccount.SUPPLIER_ADVANCES.code()).getGlBalanceInr()).isEqualByComparingTo("0");
        assertThat(rows.get(SystemAccount.SUPPLIER_ADVANCES.code()).getVarianceInr()).isEqualByComparingTo("-550");
    }

    @Test
    void journalsOnClientAndSupplierAccountsMoveTheGlAndTheSubsidiaryAlike() {
        java.util.function.Function<SystemAccount, java.util.Optional<com.voyra.crm.entity.LedgerAccount>> account = a ->
                java.util.Optional.of(com.voyra.crm.entity.LedgerAccount.builder().code(a.code()).accountType(a.accountType()).build());
        for (SystemAccount a : List.of(SystemAccount.ACCOUNTS_RECEIVABLE, SystemAccount.ACCOUNTS_PAYABLE,
                SystemAccount.CLIENT_ADVANCES_HELD, SystemAccount.SUPPLIER_ADVANCES)) {
            when(ledgerAccountRepository.findByCode(a.code())).thenReturn(account.apply(a));
        }
        java.util.function.BiFunction<String, String[], com.voyra.crm.entity.JournalLine> line = (id, dc) -> com.voyra.crm.entity.JournalLine.builder()
                .id(id).debitAmountInr(d(dc[0])).creditAmountInr(d(dc[1])).build();
        // an invoice (system) and a held advance, then JV1 Dr 2110 / Cr 1200 for C1 and JV2 Dr 2200 / Cr 1300 for V1
        when(journalLineRepository.findByAccountCode("1200")).thenReturn(List.of(line.apply("SYS", new String[]{"1000", "0"}), line.apply("J1b", new String[]{"0", "300"})));
        when(journalLineRepository.findByAccountCode("2110")).thenReturn(List.of(line.apply("ADV", new String[]{"0", "500"}), line.apply("J1a", new String[]{"300", "0"})));
        when(journalLineRepository.findByAccountCode("2120")).thenReturn(List.of());
        when(journalLineRepository.findByAccountCode("2200")).thenReturn(List.of(line.apply("J2a", new String[]{"100", "0"})));
        when(journalLineRepository.findByAccountCode("1300")).thenReturn(List.of(line.apply("J2b", new String[]{"0", "100"})));
        List<com.voyra.crm.entity.CustomerLedgerEntry> clientRows = List.of(
                com.voyra.crm.entity.CustomerLedgerEntry.builder().sourceId("I1").debitAmountInr(d("1000")).creditAmountInr(d("0")).build(),
                com.voyra.crm.entity.CustomerLedgerEntry.builder().sourceId("R1").debitAmountInr(d("0")).creditAmountInr(d("500")).build(),
                com.voyra.crm.entity.CustomerLedgerEntry.builder().sourceId("J1a").debitAmountInr(d("300")).creditAmountInr(d("0")).build(),
                com.voyra.crm.entity.CustomerLedgerEntry.builder().sourceId("J1b").debitAmountInr(d("0")).creditAmountInr(d("300")).build());
        when(customerLedgerEntryRepository.findAll()).thenReturn(clientRows);
        when(customerLedgerEntryRepository.findBySourceType(com.voyra.crm.enums.LedgerSourceType.JOURNAL)).thenReturn(clientRows.subList(2, 4));
        List<com.voyra.crm.entity.SupplierLedgerEntry> supplierRows = List.of(
                com.voyra.crm.entity.SupplierLedgerEntry.builder().sourceId("J2a").entryType(com.voyra.crm.enums.SupplierLedgerEntryType.JOURNAL).debitAmountInr(d("100")).creditAmountInr(d("0")).build(),
                com.voyra.crm.entity.SupplierLedgerEntry.builder().sourceId("J2b").entryType(com.voyra.crm.enums.SupplierLedgerEntryType.JOURNAL).debitAmountInr(d("0")).creditAmountInr(d("100")).build());
        when(supplierLedgerEntryRepository.findAll()).thenReturn(supplierRows);
        when(supplierLedgerEntryRepository.findBySourceType(com.voyra.crm.enums.SupplierLedgerSourceType.JOURNAL)).thenReturn(supplierRows);
        when(paymentReceiptRepository.findAll()).thenReturn(List.of(
                PaymentReceipt.builder().isAdvance(true).direction(ReceiptDirection.RECEIPT).amountInr(d("500")).build()));

        Map<String, ControlAccountReconciliationRowResponse> rows = service.reconcile().stream()
                .collect(Collectors.toMap(ControlAccountReconciliationRowResponse::getAccountCode, r -> r));

        assertThat(rows.get("1200").getGlBalanceInr()).isEqualByComparingTo("700");
        assertThat(rows.get("2110").getGlBalanceInr()).isEqualByComparingTo("200");
        assertThat(rows.get("2200").getGlBalanceInr()).isEqualByComparingTo("-100");
        assertThat(rows.get("1300").getGlBalanceInr()).isEqualByComparingTo("-100");
        assertThat(rows.values()).allSatisfy(r -> assertThat(r.getVarianceInr()).isEqualByComparingTo("0"));
    }
}
