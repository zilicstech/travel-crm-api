package com.voyra.crm.service;

import com.voyra.crm.dto.AuditChange;
import com.voyra.crm.dto.VisaTypeRequest;
import com.voyra.crm.dto.VisaTypeResponse;
import com.voyra.crm.entity.VisaField;
import com.voyra.crm.entity.VisaType;
import com.voyra.crm.enums.AuditEntityType;
import com.voyra.crm.enums.VisaFieldScope;
import com.voyra.crm.enums.VisaFieldType;
import com.voyra.crm.enums.VisaTypeScope;
import com.voyra.crm.exception.BookingConflictException;
import com.voyra.crm.exception.FieldValidationException;
import com.voyra.crm.exception.NotFoundException;
import com.voyra.crm.repository.VisaFieldRepository;
import com.voyra.crm.repository.VisaTypeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class VisaTypeServiceTest {

    @Mock private VisaTypeRepository repository;
    @Mock private VisaFieldRepository visaFieldRepository;
    @Mock private AuditService auditService;
    @InjectMocks private VisaTypeService service;

    private final List<VisaType> all = new ArrayList<>();

    @BeforeEach
    void setUp() {
        given(repository.findAllByOrderBySortOrderAscNameAsc()).willAnswer(inv -> all);
        given(repository.findByActiveTrueOrderBySortOrderAscNameAsc())
                .willAnswer(inv -> all.stream().filter(VisaType::isActive).toList());
        given(repository.save(any(VisaType.class))).willAnswer(inv -> inv.getArgument(0));
        given(repository.existsById(anyString())).willReturn(false);
    }

    private static VisaType type(String id, String name, VisaTypeScope scope, List<String> countries, boolean active, int order) {
        return VisaType.builder().id(id).name(name).scope(scope).countries(countries)
                .active(active).sortOrder(order).createdAt(LocalDateTime.now()).build();
    }

    private static VisaTypeRequest req(String name, VisaTypeScope scope, List<String> countries) {
        return VisaTypeRequest.builder().name(name).scope(scope).countries(countries).build();
    }

    @Test
    void listsAllActiveOrFiltersByCountry() {
        all.add(type("t1", "Tourist", VisaTypeScope.ALL, null, true, 0));
        all.add(type("t2", "Golden Visa", VisaTypeScope.COUNTRIES, List.of("United Arab Emirates", "Oman"), true, 1));
        all.add(type("t3", "Schengen", VisaTypeScope.COUNTRIES, List.of("France"), true, 2));
        all.add(type("t4", "Removed", VisaTypeScope.ALL, null, false, 3));

        assertThat(service.list(null)).extracting(VisaTypeResponse::getName)
                .containsExactly("Tourist", "Golden Visa", "Schengen");
        assertThat(service.list("   ")).extracting(VisaTypeResponse::getName)
                .containsExactly("Tourist", "Golden Visa", "Schengen");
        assertThat(service.list(" oman ")).extracting(VisaTypeResponse::getName)
                .containsExactly("Tourist", "Golden Visa");
    }

    @Test
    void createsAllAndCountryScopedVisaTypes() {
        VisaTypeResponse generic = service.create(req("  Tourist ", VisaTypeScope.ALL, List.of("ignored")));
        assertThat(generic.getName()).isEqualTo("Tourist");
        assertThat(generic.getScope()).isEqualTo(VisaTypeScope.ALL);
        assertThat(generic.getCountries()).isEmpty();
        assertThat(generic.getSortOrder()).isZero();
        verify(auditService).recordCreate(eq(AuditEntityType.VISA_TYPE), eq(generic.getId()), eq("Tourist"));

        all.add(type("t1", "Tourist", VisaTypeScope.ALL, null, true, 3));
        VisaTypeResponse specific = service.create(req("Golden Visa", VisaTypeScope.COUNTRIES, List.of(" Oman ", "Kenya")));
        assertThat(specific.getCountries()).containsExactly("Oman", "Kenya");
        assertThat(specific.getSortOrder()).isEqualTo(4);
    }

    @Test
    void validatesCountriesAndDuplicatesAndLimit() {
        assertCountriesRefused(null);
        assertCountriesRefused(List.of());
        assertCountriesRefused(List.of("  "));
        assertCountriesRefused(Arrays.asList("Kenya", null));
        assertCountriesRefused(List.of("x".repeat(101)));
        assertCountriesRefused(List.of("Kenya", "KENYA"));
        assertCountriesRefused(IntStream.range(0, 251).mapToObj(i -> "C" + i).toList());

        all.add(type("t1", "Tourist", VisaTypeScope.ALL, null, true, 0));
        assertThatThrownBy(() -> service.create(req("TOURIST", VisaTypeScope.ALL, null)))
                .isInstanceOfSatisfying(BookingConflictException.class, e -> assertThat(e.getCode()).isEqualTo("VISA_TYPE_EXISTS"));

        all.clear();
        IntStream.range(0, 50).forEach(i -> all.add(type("t" + i, "T" + i, VisaTypeScope.ALL, null, true, i)));
        all.add(type("gone", "Gone", VisaTypeScope.ALL, null, false, 99));
        assertThatThrownBy(() -> service.create(req("Extra", VisaTypeScope.ALL, null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("At most 50 visa types can be configured");
    }

    private void assertCountriesRefused(List<String> countries) {
        assertThatThrownBy(() -> service.create(req("Custom", VisaTypeScope.COUNTRIES, countries)))
                .isInstanceOfSatisfying(FieldValidationException.class, e -> assertThat(e.getField()).isEqualTo("countries"));
    }

    @Test
    void restoresARemovedVisaTypeByName() {
        VisaType otherRemoved = type("other", "Old", VisaTypeScope.ALL, null, false, 0);
        VisaType removed = type("old-id", "e-Visa", VisaTypeScope.ALL, null, false, 1);
        all.add(otherRemoved);
        all.add(removed);
        all.add(type("t1", "Tourist", VisaTypeScope.ALL, null, true, 5));

        VisaTypeResponse restored = service.create(req("E-Visa", VisaTypeScope.COUNTRIES, List.of("Kenya")));
        assertThat(restored.getId()).isEqualTo("old-id");
        assertThat(restored.isActive()).isTrue();
        assertThat(restored.getName()).isEqualTo("E-Visa");
        assertThat(restored.getScope()).isEqualTo(VisaTypeScope.COUNTRIES);
        assertThat(restored.getCountries()).containsExactly("Kenya");
        assertThat(restored.getSortOrder()).isEqualTo(6);
        verify(auditService).recordUpdate(eq(AuditEntityType.VISA_TYPE), eq("old-id"), eq("E-Visa"), anyList());
    }

    @Test
    void updatesVisaTypeAndPropagatesNameToConfiguredFields() {
        VisaType existing = type("t1", "e-Visa", VisaTypeScope.ALL, null, true, 0);
        VisaType other = type("t2", "Tourist", VisaTypeScope.ALL, null, true, 1);
        VisaType inactive = type("t3", "Retired", VisaTypeScope.ALL, null, false, 2);
        all.addAll(List.of(existing, other, inactive));
        given(repository.findById("t1")).willReturn(Optional.of(existing));
        given(repository.findById("t3")).willReturn(Optional.of(inactive));
        given(repository.findById("missing")).willReturn(Optional.empty());

        VisaField matching = VisaField.builder().id("f1").scope(VisaFieldScope.COUNTRY).country("Kenya").label("EVISA")
                .type(VisaFieldType.FILE).visaTypes(new ArrayList<>(List.of("E-VISA", "Tourist"))).active(true).build();
        VisaField untouched = VisaField.builder().id("f2").scope(VisaFieldScope.COMMON).label("Note")
                .type(VisaFieldType.TEXT).visaTypes(List.of("Tourist")).active(true).build();
        VisaField allTypes = VisaField.builder().id("f3").scope(VisaFieldScope.COMMON).label("Passport")
                .type(VisaFieldType.FILE).visaTypes(null).active(true).build();
        given(visaFieldRepository.findAll()).willReturn(List.of(matching, untouched, allTypes));

        VisaTypeResponse updated = service.update("t1", req("Electronic Visa", VisaTypeScope.COUNTRIES, List.of("Kenya")));
        assertThat(updated.getName()).isEqualTo("Electronic Visa");
        assertThat(updated.getScope()).isEqualTo(VisaTypeScope.COUNTRIES);
        assertThat(updated.getCountries()).containsExactly("Kenya");
        assertThat(matching.getVisaTypes()).containsExactly("Electronic Visa", "Tourist");
        verify(visaFieldRepository).save(matching);
        verify(visaFieldRepository, never()).save(untouched);
        verify(visaFieldRepository, never()).save(allTypes);

        ArgumentCaptor<List<AuditChange>> changes = ArgumentCaptor.forClass(List.class);
        verify(auditService).recordUpdate(eq(AuditEntityType.VISA_TYPE), eq("t1"), eq("Electronic Visa"), changes.capture());
        assertThat(changes.getValue()).extracting(AuditChange::getField).containsExactly("name", "scope", "countries");

        // No-op update records empty change list; switching back to ALL clears countries
        VisaTypeResponse unchanged = service.update("t1", req("Electronic Visa", VisaTypeScope.COUNTRIES, List.of("Kenya")));
        assertThat(unchanged.getCountries()).containsExactly("Kenya");
        VisaTypeResponse toAll = service.update("t1", req("Electronic Visa", VisaTypeScope.ALL, null));
        assertThat(toAll.getCountries()).isEmpty();

        assertThatThrownBy(() -> service.update("t1", req("tourist", VisaTypeScope.ALL, null)))
                .isInstanceOf(BookingConflictException.class);
        assertThatThrownBy(() -> service.update("t3", req("Retired", VisaTypeScope.ALL, null)))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.update("missing", req("X", VisaTypeScope.ALL, null)))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void softDeletesVisaType() {
        VisaType existing = type("t1", "Transit", VisaTypeScope.ALL, null, true, 0);
        given(repository.findById("t1")).willReturn(Optional.of(existing));

        service.delete("t1");
        assertThat(existing.isActive()).isFalse();
        verify(repository).save(existing);
        verify(auditService).recordDelete(eq(AuditEntityType.VISA_TYPE), eq("t1"), eq("Transit"), anyList());

        assertThatThrownBy(() -> service.delete("t1")).isInstanceOf(NotFoundException.class);
    }
}
