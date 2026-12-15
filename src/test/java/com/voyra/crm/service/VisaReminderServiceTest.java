package com.voyra.crm.service;

import com.voyra.crm.dto.VisaReminderResponse;
import com.voyra.crm.entity.Visa;
import com.voyra.crm.entity.VisaField;
import com.voyra.crm.enums.UserType;
import com.voyra.crm.enums.VisaFieldScope;
import com.voyra.crm.enums.VisaFieldType;
import com.voyra.crm.repository.VisaFieldRepository;
import com.voyra.crm.repository.VisaRepository;
import com.voyra.crm.security.CustomUserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class VisaReminderServiceTest {

    @Mock private VisaFieldRepository fieldRepository;
    @Mock private VisaRepository visaRepository;
    @InjectMocks private VisaReminderService service;

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static void signIn(UserType type) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new CustomUserPrincipal("A1", "user", type, "T1"), null, List.of()));
    }

    private static VisaField date(String id, VisaFieldScope scope, String country, List<String> types) {
        return VisaField.builder().id(id).scope(scope).country(country).label(id.toUpperCase()).type(VisaFieldType.DATE)
                .visaTypes(types).remindBefore(true).active(true).build();
    }

    private static Visa visa(long caseNo, String country, String type, Map<String, String> values) {
        return Visa.builder().id("V" + caseNo).caseNo(caseNo).memberName("Rohit").clientName("Acme").passportNumber("W1")
                .country(country).visaType(type).fieldValues(new HashMap<>(values)).build();
    }

    @Test
    void listsTodaysAndTomorrowsDatesOfFieldsTheCaseStillAsks() {
        signIn(UserType.AGENT);
        // 2026-12-11 20:00 UTC is already 2026-12-12 in India
        service.clock = Clock.fixed(Instant.parse("2026-12-11T20:00:00Z"), ZoneOffset.UTC);
        VisaField fp = date("fp", VisaFieldScope.COUNTRY, "United Arab Emirates", List.of("Employment"));
        VisaField a2a = date("a2a", VisaFieldScope.COUNTRY, "United Arab Emirates", List.of("A2A"));
        VisaField any = date("any", VisaFieldScope.COMMON, null, null);
        given(fieldRepository.findByActiveTrueAndRemindBeforeTrue()).willReturn(List.of(fp, a2a, any));
        given(visaRepository.findAll(any(Specification.class))).willReturn(List.of(
                visa(7, "united arab emirates", "employment", Map.of("fp", "2026-12-13", "any", "2026-12-12")),
                visa(3, "United Arab Emirates", "A2A", Map.of("a2a", "2026-12-12", "fp", "2026-12-12")),
                visa(5, "Oman", "A2A", Map.of("a2a", "2026-12-12", "any", "2026-12-11")),
                visa(9, "United Arab Emirates", "A2A", Map.of("a2a", "2026-12-14"))));

        List<VisaReminderResponse> rows = service.due();

        assertThat(rows).extracting(VisaReminderResponse::getCaseNo, VisaReminderResponse::getFieldLabel, VisaReminderResponse::getDate)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(3L, "A2A", LocalDate.of(2026, 12, 12)),
                        org.assertj.core.groups.Tuple.tuple(7L, "ANY", LocalDate.of(2026, 12, 12)),
                        org.assertj.core.groups.Tuple.tuple(7L, "FP", LocalDate.of(2026, 12, 13)));
        assertThat(rows.get(0)).extracting(VisaReminderResponse::getVisaId, VisaReminderResponse::getMemberName,
                VisaReminderResponse::getClientName, VisaReminderResponse::getPassportNumber, VisaReminderResponse::getVisaType)
                .containsExactly("V3", "Rohit", "Acme", "W1", "A2A");
    }

    @Test
    void noReminderFieldsMeansNoQuery() {
        given(fieldRepository.findByActiveTrueAndRemindBeforeTrue()).willReturn(List.of());
        assertThat(service.due()).isEmpty();
        verifyNoInteractions(visaRepository);
    }

    @Test
    void theOwnerSeesEveryCase() {
        signIn(UserType.AGENCY_OWNER);
        given(fieldRepository.findByActiveTrueAndRemindBeforeTrue()).willReturn(List.of(date("any", VisaFieldScope.COMMON, null, null)));
        given(visaRepository.findAll(any(Specification.class))).willReturn(List.of());
        assertThat(service.due()).isEmpty();
    }
}
