package com.voyra.crm.service;

import com.voyra.crm.dto.AuditChange;
import com.voyra.crm.dto.VisaExpiringResponse;
import com.voyra.crm.dto.VisaFollowUpRequest;
import com.voyra.crm.dto.VisaFollowUpResponse;
import com.voyra.crm.entity.Visa;
import com.voyra.crm.entity.VisaFollowUp;
import com.voyra.crm.enums.AuditEntityType;
import com.voyra.crm.enums.FollowUpStatus;
import com.voyra.crm.enums.UserType;
import com.voyra.crm.enums.VisaFollowUpOutcome;
import com.voyra.crm.exception.BookingConflictException;
import com.voyra.crm.exception.FieldValidationException;
import com.voyra.crm.exception.NotFoundException;
import com.voyra.crm.repository.VisaFollowUpRepository;
import com.voyra.crm.repository.VisaRepository;
import com.voyra.crm.security.CustomUserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class VisaFollowUpServiceTest {

    @Mock private VisaRepository visaRepository;
    @Mock private VisaFollowUpRepository followUpRepository;
    @Mock private VisaService visaService;
    @Mock private AuditService auditService;
    @Mock private AuthorResolver authorResolver;
    @InjectMocks private VisaFollowUpService service;

    // 2026-12-14 20:00 UTC is already 2026-12-15 in India
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 15);

    private static Visa visa(String id, String agentId) {
        return Visa.builder().id(id).caseNo(7L).agentId(agentId).memberName("Rohit").clientName("Acme").passportNumber("W1")
                .country("United Arab Emirates").visaType("Employment").expiryDate(TODAY.plusDays(12)).build();
    }

    private static void signIn(UserType type) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new CustomUserPrincipal("A1", "user", type, "T1"), null, List.of()));
    }

    @BeforeEach
    void setUp() {
        service.clock = Clock.fixed(Instant.parse("2026-12-14T20:00:00Z"), ZoneOffset.UTC);
        signIn(UserType.AGENT);
        given(authorResolver.resolveCurrentAuthor()).willReturn(new AuthorResolver.AuthorInfo("A1", "Mitali"));
        given(followUpRepository.save(any())).willAnswer(inv -> inv.getArgument(0));
        given(followUpRepository.existsById(anyString())).willReturn(false);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void expiringListsUntoldCasesUpTo15DaysAheadWithDaysLeft() {
        Visa soon = visa("V1", "A1");
        Visa gone = visa("V2", "A1");
        gone.setExpiryDate(TODAY.minusDays(2));
        given(visaRepository.findExpiringUntold(TODAY.minusDays(30), TODAY.plusDays(15), "A1")).willReturn(List.of(gone, soon));

        List<VisaExpiringResponse> rows = service.expiring();

        assertThat(rows).extracting(VisaExpiringResponse::getVisaId, VisaExpiringResponse::getDaysLeft)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("V2", -2L), org.assertj.core.groups.Tuple.tuple("V1", 12L));
        assertThat(rows.get(1)).extracting(VisaExpiringResponse::getCaseNo, VisaExpiringResponse::getMemberName, VisaExpiringResponse::getClientName,
                VisaExpiringResponse::getPassportNumber, VisaExpiringResponse::getCountry, VisaExpiringResponse::getVisaType, VisaExpiringResponse::getExpiryDate)
                .containsExactly(7L, "Rohit", "Acme", "W1", "United Arab Emirates", "Employment", TODAY.plusDays(12));

        signIn(UserType.AGENCY_OWNER);
        service.expiring();
        verify(visaRepository).findExpiringUntold(TODAY.minusDays(30), TODAY.plusDays(15), null);
    }

    @Test
    void openFollowUpsAreTheCallersSoonestDueFirstUndatedLast() {
        assertThat(service.open()).isEmpty();

        VisaFollowUp undated = VisaFollowUp.builder().id("F1").visaId("V1").outcome(VisaFollowUpOutcome.EXTENSION).status(FollowUpStatus.OPEN).build();
        VisaFollowUp later = VisaFollowUp.builder().id("F2").visaId("V1").outcome(VisaFollowUpOutcome.VISA_CHANGE).dueDate(TODAY.plusDays(5))
                .status(FollowUpStatus.OPEN).build();
        VisaFollowUp soon = VisaFollowUp.builder().id("F3").visaId("V1").outcome(VisaFollowUpOutcome.COUNTRY_EXIT).dueDate(TODAY)
                .status(FollowUpStatus.OPEN).createdByName("Mitali").build();
        VisaFollowUp others = VisaFollowUp.builder().id("F4").visaId("V9").outcome(VisaFollowUpOutcome.EXTENSION).status(FollowUpStatus.OPEN).build();
        given(followUpRepository.findByStatusOrderByCreatedAtAsc(FollowUpStatus.OPEN)).willReturn(List.of(undated, later, soon, others));
        given(visaRepository.findAllById(List.of("V1", "V9"))).willReturn(List.of(visa("V1", "A1"), visa("V9", "A2")));

        List<VisaFollowUpResponse> rows = service.open();

        // an agent sees only their own cases' follow-ups
        assertThat(rows).extracting(VisaFollowUpResponse::getId).containsExactly("F3", "F2", "F1");
        assertThat(rows.get(0)).extracting(VisaFollowUpResponse::getVisaId, VisaFollowUpResponse::getCaseNo, VisaFollowUpResponse::getOutcome,
                VisaFollowUpResponse::getCreatedByName, VisaFollowUpResponse::getExpiryDate)
                .containsExactly("V1", 7L, VisaFollowUpOutcome.COUNTRY_EXIT, "Mitali", TODAY.plusDays(12));

        signIn(UserType.AGENCY_OWNER);
        assertThat(service.open()).hasSize(4);
    }

    @Test
    void informingTheClientOpensAFollowUpAndRecordsItOnTheCase() {
        given(visaService.findAccessibleVisa("V1")).willReturn(visa("V1", "A1"));
        VisaFollowUpResponse out = service.inform("V1", VisaFollowUpRequest.builder().outcome(VisaFollowUpOutcome.EXTENSION)
                .note("  Wants 30 days  ").dueDate(TODAY).build());

        assertThat(out).extracting(VisaFollowUpResponse::getOutcome, VisaFollowUpResponse::getNote, VisaFollowUpResponse::getDueDate,
                VisaFollowUpResponse::getStatus, VisaFollowUpResponse::getCreatedByName)
                .containsExactly(VisaFollowUpOutcome.EXTENSION, "Wants 30 days", TODAY, FollowUpStatus.OPEN, "Mitali");
        assertThat(out.getCreatedAt()).isNotNull();
        // it is about this expiry only: an extended visa is reminded again
        verify(followUpRepository).save(org.mockito.ArgumentMatchers.argThat(f -> TODAY.plusDays(12).equals(f.getVisaExpiry())));
        ArgumentCaptor<List<AuditChange>> changes = ArgumentCaptor.forClass(List.class);
        verify(auditService).recordUpdate(eq(AuditEntityType.VISA), eq("V1"), eq("Acme / United Arab Emirates"), changes.capture());
        assertThat(changes.getValue()).extracting(AuditChange::getField, AuditChange::getNewValue)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("Client informed of visa expiry", "Extension"));

        assertThat(service.inform("V1", VisaFollowUpRequest.builder().outcome(VisaFollowUpOutcome.VISA_CHANGE).note("  ").build()).getNote()).isNull();
        assertThat(service.inform("V1", VisaFollowUpRequest.builder().outcome(VisaFollowUpOutcome.COUNTRY_EXIT).build()).getNote()).isNull();
    }

    @Test
    void informingIsRefusedWithAPastDateOrWhileAFollowUpIsOpen() {
        given(visaService.findAccessibleVisa("V1")).willReturn(visa("V1", "A1"));
        assertThatThrownBy(() -> service.inform("V1", VisaFollowUpRequest.builder().outcome(VisaFollowUpOutcome.EXTENSION).dueDate(TODAY.minusDays(1)).build()))
                .isInstanceOfSatisfying(FieldValidationException.class, e -> {
                    assertThat(e.getField()).isEqualTo("dueDate");
                    assertThat(e.getMessage()).isEqualTo("The follow-up date can't be in the past");
                });
        Visa undated = visa("V2", "A1");
        undated.setExpiryDate(null);
        given(visaService.findAccessibleVisa("V2")).willReturn(undated);
        assertThatThrownBy(() -> service.inform("V2", VisaFollowUpRequest.builder().outcome(VisaFollowUpOutcome.EXTENSION).build()))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Enter the visa's expiry date first");
        given(followUpRepository.existsByVisaIdAndStatus("V1", FollowUpStatus.OPEN)).willReturn(true);
        assertThatThrownBy(() -> service.inform("V1", VisaFollowUpRequest.builder().outcome(VisaFollowUpOutcome.EXTENSION).build()))
                .isInstanceOfSatisfying(BookingConflictException.class, e -> assertThat(e.getCode()).isEqualTo("VISA_FOLLOW_UP_OPEN"));
        verify(followUpRepository, never()).save(any());
        // the case is locked before the check, so two people at once can't both pass it
        InOrder order = inOrder(visaRepository, followUpRepository);
        order.verify(visaRepository).findByIdForUpdate("V1");
        order.verify(followUpRepository).existsByVisaIdAndStatus("V1", FollowUpStatus.OPEN);
    }

    @Test
    void accomplishingClosesTheFollowUpOnceAndRecordsWho() {
        given(visaService.findAccessibleVisa("V1")).willReturn(visa("V1", "A1"));
        VisaFollowUp f = VisaFollowUp.builder().id("F1").visaId("V1").outcome(VisaFollowUpOutcome.COUNTRY_EXIT).status(FollowUpStatus.OPEN)
                .createdAt(LocalDateTime.of(2026, 12, 14, 10, 0)).build();
        given(followUpRepository.findByIdAndVisaId("F1", "V1")).willReturn(Optional.of(f));
        given(followUpRepository.findByIdAndVisaId("F9", "V1")).willReturn(Optional.empty());

        VisaFollowUpResponse out = service.accomplish("V1", "F1");

        assertThat(out.getStatus()).isEqualTo(FollowUpStatus.DONE);
        assertThat(out.getDoneByName()).isEqualTo("Mitali");
        assertThat(out.getDoneAt()).isNotNull();
        verify(auditService).recordUpdate(eq(AuditEntityType.VISA), eq("V1"), anyString(), anyList());
        assertThatThrownBy(() -> service.accomplish("V1", "F1"))
                .isInstanceOfSatisfying(BookingConflictException.class, e -> assertThat(e.getCode()).isEqualTo("VISA_FOLLOW_UP_DONE"));
        assertThatThrownBy(() -> service.accomplish("V1", "F9")).isInstanceOf(NotFoundException.class);
    }
}
