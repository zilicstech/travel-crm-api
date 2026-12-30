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
import com.voyra.crm.enums.UserType;
import com.voyra.crm.repository.ClientRepository;
import com.voyra.crm.repository.CustomerLedgerEntryRepository;
import com.voyra.crm.repository.SupplierLedgerEntryRepository;
import com.voyra.crm.repository.VendorRepository;
import com.voyra.crm.security.CustomUserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JournalPartyLedgerWriterTest {

    @Mock CustomerLedgerEntryRepository customerLedger;
    @Mock SupplierLedgerEntryRepository supplierLedger;
    @Mock ClientRepository clientRepository;
    @Mock VendorRepository vendorRepository;
    @InjectMocks JournalPartyLedgerWriter writer;

    @BeforeEach
    void signIn() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new CustomUserPrincipal("AC1", "neha", UserType.ACCOUNTANT, "T1"), null, List.of()));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private static LedgerAccount account(String code, String name, boolean control, ControlAccountOf of) {
        return LedgerAccount.builder().code(code).name(name).isControl(control).controlOf(of).build();
    }

    @Test
    void aControlAccountNeedsALivePartyOfItsKindAndAnyOtherAccountTakesNone() {
        LedgerAccount receivable = account("1200", "Accounts Receivable", true, ControlAccountOf.ACCOUNTS_RECEIVABLE);
        LedgerAccount payable = account("2200", "Accounts Payable", true, ControlAccountOf.ACCOUNTS_PAYABLE);
        LedgerAccount bank = account("1110", "Bank Accounts", false, null);
        assertThat(JournalPartyLedgerWriter.partyTypeOf(receivable)).isEqualTo("CLIENT");
        assertThat(JournalPartyLedgerWriter.partyTypeOf(account("1300", "Supplier Advances", true, ControlAccountOf.SUPPLIER_ADVANCES))).isEqualTo("VENDOR");

        assertThatThrownBy(() -> writer.check(receivable, null, null)).hasMessage("Pick the client for Accounts Receivable");
        assertThatThrownBy(() -> writer.check(receivable, "CLIENT", " ")).hasMessage("Pick the client for Accounts Receivable");
        assertThatThrownBy(() -> writer.check(receivable, "VENDOR", "V1")).hasMessage("Pick the client for Accounts Receivable");
        assertThatThrownBy(() -> writer.check(payable, "CLIENT", "C1")).hasMessage("Pick the supplier for Accounts Payable");

        when(clientRepository.findById("C1")).thenReturn(Optional.of(Client.builder().id("C1").isActive(true).build()));
        when(clientRepository.findById("C2")).thenReturn(Optional.of(Client.builder().id("C2").isActive(false).build()));
        when(clientRepository.findById("C9")).thenReturn(Optional.empty());
        assertThatCode(() -> writer.check(receivable, "CLIENT", "C1")).doesNotThrowAnyException();
        assertThatThrownBy(() -> writer.check(receivable, "CLIENT", "C2")).hasMessage("That client no longer exists or is inactive");
        assertThatThrownBy(() -> writer.check(receivable, "CLIENT", "C9")).hasMessage("That client no longer exists or is inactive");

        when(vendorRepository.findById("V1")).thenReturn(Optional.of(Vendor.builder().id("V1").isActive(true).build()));
        when(vendorRepository.findById("V2")).thenReturn(Optional.empty());
        assertThatCode(() -> writer.check(payable, "VENDOR", "V1")).doesNotThrowAnyException();
        assertThatThrownBy(() -> writer.check(payable, "VENDOR", "V2")).hasMessage("That supplier no longer exists or is inactive");

        assertThatCode(() -> writer.check(bank, null, null)).doesNotThrowAnyException();
        assertThatCode(() -> writer.check(bank, " ", "")).doesNotThrowAnyException();
        assertThatThrownBy(() -> writer.check(bank, "CLIENT", null))
                .hasMessage("Only a client or supplier account takes a party - 1110 Bank Accounts does not");
        assertThatThrownBy(() -> writer.check(bank, null, "C1")).hasMessageStartingWith("Only a client or supplier account");
    }

    @Test
    void eachPartyLineWritesOneRowWithItsOwnOrTheJournalsNarration() {
        JournalEntry entry = JournalEntry.builder().id("J1").entryNumber("JNV/2026-27/0009").entryDate(LocalDate.of(2026, 12, 30))
                .narration("Advance set off").bookingId("B1").build();
        JournalLine client = JournalLine.builder().id("L1").partyType("CLIENT").partyId("C1").currencyCode("INR").fxRateToInr(BigDecimal.ONE)
                .debitAmount(new BigDecimal("300")).creditAmount(BigDecimal.ZERO).debitAmountInr(new BigDecimal("300")).creditAmountInr(BigDecimal.ZERO).build();
        JournalLine supplier = JournalLine.builder().id("L2").partyType("VENDOR").partyId("V1").currencyCode("USD").fxRateToInr(new BigDecimal("85"))
                .debitAmount(BigDecimal.ZERO).creditAmount(new BigDecimal("2")).debitAmountInr(BigDecimal.ZERO).creditAmountInr(new BigDecimal("170"))
                .narration("Fee due").build();
        JournalLine blankNote = client.toBuilder().id("L3").narration(" ").build();
        JournalLine bank = JournalLine.builder().id("L4").build();

        writer.write(entry, List.of(client, supplier, blankNote, bank));

        ArgumentCaptor<CustomerLedgerEntry> rows = ArgumentCaptor.forClass(CustomerLedgerEntry.class);
        verify(customerLedger, org.mockito.Mockito.times(2)).save(rows.capture());
        CustomerLedgerEntry row = rows.getAllValues().get(0);
        assertThat(row.getClientId()).isEqualTo("C1");
        assertThat(row.getEntryType()).isEqualTo(LedgerEntryType.JOURNAL);
        assertThat(row.getSourceType()).isEqualTo(LedgerSourceType.JOURNAL);
        assertThat(row.getSourceId()).isEqualTo("L1");
        assertThat(row.getDocumentNumber()).isEqualTo("JNV/2026-27/0009");
        assertThat(row.getNarration()).isEqualTo("Advance set off");
        assertThat(row.getBookingId()).isEqualTo("B1");
        assertThat(row.getDebitAmountInr()).isEqualByComparingTo("300");
        assertThat(row.getCreatedBy()).isEqualTo("AC1");
        assertThat(rows.getAllValues().get(1).getNarration()).isEqualTo("Advance set off");

        ArgumentCaptor<SupplierLedgerEntry> sup = ArgumentCaptor.forClass(SupplierLedgerEntry.class);
        verify(supplierLedger).save(sup.capture());
        assertThat(sup.getValue().getVendorId()).isEqualTo("V1");
        assertThat(sup.getValue().getEntryType()).isEqualTo(SupplierLedgerEntryType.JOURNAL);
        assertThat(sup.getValue().getSourceType()).isEqualTo(SupplierLedgerSourceType.JOURNAL);
        assertThat(sup.getValue().getNarration()).isEqualTo("Fee due");
        assertThat(sup.getValue().getCurrencyCode()).isEqualTo("USD");
        assertThat(sup.getValue().getCreditAmount()).isEqualByComparingTo("2");
        assertThat(sup.getValue().getCreditAmountInr()).isEqualByComparingTo("170");
    }

    @Test
    void namesReadEachKindOfPartyOnceAndSkipLinesWithoutOne() {
        com.voyra.crm.entity.Client asha = new com.voyra.crm.entity.Client();
        asha.setId("c1");
        asha.setName("Asha");
        com.voyra.crm.entity.Vendor hub = new com.voyra.crm.entity.Vendor();
        hub.setId("v1");
        hub.setName("Air Hub");
        when(clientRepository.findAllById(List.of("c1"))).thenReturn(List.of(asha));
        when(vendorRepository.findAllById(List.of("v1"))).thenReturn(List.of(hub));
        List<JournalLine> lines = List.of(
                JournalLine.builder().partyType("CLIENT").partyId("c1").build(),
                JournalLine.builder().partyType("CLIENT").partyId("c1").build(),
                JournalLine.builder().partyType("CLIENT").build(),
                JournalLine.builder().partyType("VENDOR").partyId("v1").build(),
                JournalLine.builder().partyType("VENDOR").build(),
                JournalLine.builder().build());

        assertThat(writer.names(lines)).containsExactlyInAnyOrderEntriesOf(java.util.Map.of("c1", "Asha", "v1", "Air Hub"));
        assertThat(writer.names(List.of(JournalLine.builder().build()))).isEmpty();
        verify(clientRepository).findAllById(List.of("c1"));
    }

    @Test
    void deleteRemovesBothLedgersRowsOfTheLines() {
        writer.delete(List.of("L1", "L2"));
        verify(customerLedger).deleteBySourceTypeAndSourceIdIn(LedgerSourceType.JOURNAL, List.of("L1", "L2"));
        verify(supplierLedger).deleteBySourceTypeAndSourceIdIn(SupplierLedgerSourceType.JOURNAL, List.of("L1", "L2"));
    }
}
