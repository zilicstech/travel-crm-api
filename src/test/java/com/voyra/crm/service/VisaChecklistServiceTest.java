package com.voyra.crm.service;

import com.voyra.crm.context.TenantContext;
import com.voyra.crm.entity.Tenant;
import com.voyra.crm.entity.VisaField;
import com.voyra.crm.enums.VisaFieldScope;
import com.voyra.crm.enums.VisaFieldType;
import com.voyra.crm.exception.FieldValidationException;
import com.voyra.crm.exception.NotFoundException;
import com.voyra.crm.repository.TenantRepository;
import com.voyra.crm.repository.VisaFieldRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class VisaChecklistServiceTest {

    @Mock private VisaFieldRepository fieldRepository;
    @Mock private TenantRepository tenantRepository;
    @Mock private AgencyLogoLoader agencyLogoLoader;
    @Mock private com.voyra.crm.repository.ClientRepository clientRepository;
    @Mock private com.voyra.crm.repository.MemberRepository memberRepository;
    @InjectMocks private VisaChecklistService service;

    private static VisaField field(String id, String label, VisaFieldType type) {
        return VisaField.builder().id(id).scope(VisaFieldScope.COUNTRY).country("United Arab Emirates").label(label)
                .type(type).options(List.of()).mandatory(true).active(true).build();
    }

    @BeforeEach
    void setUp() {
        TenantContext.setTenantId("T1");
        // 20:00 UTC on the 26th is already the 27th in India
        service.clock = Clock.fixed(Instant.parse("2026-11-26T20:00:00Z"), ZoneOffset.UTC);
        given(fieldRepository.findActiveCountries()).willReturn(List.of("Kenya", "United Arab Emirates"));
        VisaField workOnly = field("F3", "Work permit", VisaFieldType.FILE);
        workOnly.setVisaTypes(List.of("Work"));
        given(fieldRepository.findActiveFor("United Arab Emirates")).willReturn(List.of(
                field("F1", "Passport scan", VisaFieldType.FILE), field("F2", "MEDICAL", VisaFieldType.DROPDOWN), workOnly));
        given(tenantRepository.findById("T1")).willReturn(Optional.of(Tenant.builder().id("T1").agencyName("Sky Tours").build()));
        given(agencyLogoLoader.load(any())).willReturn(null);
    }

    private static String text(byte[] pdf) {
        try {
            return new com.lowagie.text.pdf.parser.PdfTextExtractor(new com.lowagie.text.pdf.PdfReader(pdf)).getTextFromPage(1);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void theCountryIsMatchedIgnoringCaseAndSkippedFieldsAreLeftOff() {
        VisaChecklistService.ChecklistPdf pdf = service.pdf("  united arab emirates ", "  ", List.of("F2", "unknown"), null, null);

        assertThat(pdf.fileName()).isEqualTo("visa-checklist-united-arab-emirates.pdf");
        String text = text(pdf.bytes());
        assertThat(text).contains("Sky Tours", "United Arab Emirates visa", "Original passport", "Recent passport-size photographs",
                "PAN card copy", "Passport scan", "Work permit", "Prepared 27 Nov 2026").doesNotContain("MEDICAL");
    }

    @Test
    void nothingSkippedKeepsEveryFieldAndVisaTypeNarrowsIt() {
        assertThat(text(service.pdf("United Arab Emirates", null, null, null, null).bytes()))
                .contains("Original passport", "Passport scan", "MEDICAL", "Work permit");

        VisaChecklistService.ChecklistPdf tourist = service.pdf("United Arab Emirates", " Tourist ", null, null, null);
        assertThat(tourist.fileName()).isEqualTo("visa-checklist-united-arab-emirates-tourist.pdf");
        assertThat(text(tourist.bytes()))
                .contains("United Arab Emirates (Tourist) visa", "Passport scan", "MEDICAL")
                .doesNotContain("Work permit");
    }

    @Test
    void aCountryWithoutItsOwnFieldsIsNotFound() {
        assertThatThrownBy(() -> service.pdf("France", null, null, null, null)).isInstanceOf(NotFoundException.class)
                .hasMessage("No visa fields are set up for this country");
        assertThatThrownBy(() -> service.pdf(null, null, null, null, null)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void skippingEverythingIsRefused() {
        assertThat(text(service.pdf("United Arab Emirates", null, List.of("basic:passport", "basic:pan"), null, null).bytes()))
                .doesNotContain("Original passport").doesNotContain("PAN card copy").contains("Recent passport-size photographs");
        List<String> all = new java.util.ArrayList<>(List.of("F1", "F2", "F3"));
        VisaChecklistService.BASICS.forEach(b -> all.add(b.id()));
        assertThatThrownBy(() -> service.pdf("United Arab Emirates", null, all, null, null))
                .isInstanceOf(FieldValidationException.class).hasMessage("Keep at least one item on the checklist");
    }

    /** Client 2026-12-21: the PDF says whom it is for. */
    @Test
    void aChosenClientAndTravellerArePrinted() {
        given(clientRepository.findById("C1")).willReturn(Optional.of(com.voyra.crm.entity.Client.builder().id("C1").name("Ajay Kumar").build()));
        given(clientRepository.findById("C2")).willReturn(Optional.of(com.voyra.crm.entity.Client.builder().id("C2").name("Acme Travels").build()));
        given(memberRepository.findByClientIdAndTypeAndIsActiveTrue("C1", com.voyra.crm.enums.MemberType.CLIENT)).willReturn(Optional.of(
                com.voyra.crm.entity.Member.builder().phone("9876543210").email("ajay@example.test").build()));
        given(memberRepository.findByMemberIdAndClientId("M2", "C1")).willReturn(Optional.of(
                com.voyra.crm.entity.Member.builder().name("Priya Kumar").passportNumber("Z1234567").build()));
        given(memberRepository.findByMemberIdAndClientId("M3", "C1")).willReturn(Optional.of(
                com.voyra.crm.entity.Member.builder().name("Baby Kumar").build()));
        String uae = "United Arab Emirates";

        assertThat(text(service.pdf(uae, null, null, "C1", "M2").bytes())).contains("Prepared for Ajay Kumar", "9876543210",
                "ajay@example.test", "Traveller: Priya Kumar", "Passport Z1234567");
        assertThat(text(service.pdf(uae, null, null, "C1", "M3").bytes())).contains("Traveller: Baby Kumar").doesNotContain("Passport Z");
        assertThat(text(service.pdf(uae, null, null, "C2", " ").bytes())).contains("Prepared for Acme Travels").doesNotContain("Traveller:");
        assertThat(text(service.pdf(uae, null, null, "C2", null).bytes())).contains("Prepared for Acme Travels");
        assertThat(text(service.pdf(uae, null, null, " ", "M2").bytes())).doesNotContain("Prepared for");

        assertThatThrownBy(() -> service.pdf(uae, null, null, "C9", null)).isInstanceOf(NotFoundException.class).hasMessage("Client not found");
        assertThatThrownBy(() -> service.pdf(uae, null, null, "C2", "M2")).isInstanceOf(com.voyra.crm.exception.FieldValidationException.class)
                .hasMessage("That traveller is not one of this client's");
    }
}
