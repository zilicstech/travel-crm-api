package com.voyra.crm.service;

import com.voyra.crm.dto.AuditChange;
import com.voyra.crm.dto.VisaTypeRequest;
import com.voyra.crm.dto.VisaTypeResponse;
import com.voyra.crm.entity.VisaField;
import com.voyra.crm.entity.VisaType;
import com.voyra.crm.enums.AuditEntityType;
import com.voyra.crm.enums.VisaTypeScope;
import com.voyra.crm.exception.BookingConflictException;
import com.voyra.crm.exception.FieldValidationException;
import com.voyra.crm.exception.NotFoundException;
import com.voyra.crm.repository.VisaFieldRepository;
import com.voyra.crm.repository.VisaTypeRepository;
import com.voyra.crm.security.SecurityContextUtil;
import com.voyra.crm.util.UniqueIdResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Visa types configured by the agency owner: generic ones for all countries (Tourist, Transit, e-Visa, ...) or
 * country-specific ones for selected countries. Removing a type deactivates it; re-adding the same name restores it.
 */
@Service
@RequiredArgsConstructor
public class VisaTypeService {

    static final int MAX_VISA_TYPES = 50;
    static final int MAX_COUNTRIES = 250;
    static final int MAX_COUNTRY_LENGTH = 100;

    private final VisaTypeRepository repository;
    private final VisaFieldRepository visaFieldRepository;
    private final AuditService auditService;

    /** Active visa types; when {@code country} is given, only types for ALL countries or including that country. */
    @Transactional(readOnly = true)
    public List<VisaTypeResponse> list(String country) {
        List<VisaType> active = repository.findByActiveTrueOrderBySortOrderAscNameAsc();
        String wanted = country == null ? "" : country.trim();
        if (wanted.isEmpty()) {
            return active.stream().map(VisaTypeService::toResponse).toList();
        }
        return active.stream().filter(t -> appliesTo(t, wanted)).map(VisaTypeService::toResponse).toList();
    }

    @Transactional
    public VisaTypeResponse create(VisaTypeRequest request) {
        String name = request.getName().trim();
        List<String> countries = countriesOf(request.getScope(), request.getCountries());
        List<VisaType> all = repository.findAllByOrderBySortOrderAscNameAsc();
        rejectTakenName(all, name, null);
        if (all.stream().filter(VisaType::isActive).count() >= MAX_VISA_TYPES) {
            throw new IllegalArgumentException("At most " + MAX_VISA_TYPES + " visa types can be configured");
        }
        int next = all.stream().filter(VisaType::isActive).mapToInt(VisaType::getSortOrder).max().orElse(-1) + 1;
        LocalDateTime now = LocalDateTime.now();
        String by = SecurityContextUtil.getCurrentUserId().orElse(null);

        VisaType removed = all.stream()
                .filter(t -> !t.isActive() && t.getName().equalsIgnoreCase(name))
                .findFirst()
                .orElse(null);
        if (removed != null) {
            removed.setActive(true);
            removed.setName(name);
            removed.setScope(request.getScope());
            removed.setCountries(countries);
            removed.setSortOrder(next);
            removed.setUpdatedAt(now);
            removed.setUpdatedBy(by);
            repository.save(removed);
            auditService.recordUpdate(AuditEntityType.VISA_TYPE, removed.getId(), name,
                    List.of(change("active", false, true)));
            return toResponse(removed);
        }

        VisaType created = repository.save(VisaType.builder()
                .id(UniqueIdResolver.resolve(repository::existsById))
                .name(name)
                .scope(request.getScope())
                .countries(countries)
                .sortOrder(next)
                .active(true)
                .createdAt(now)
                .createdBy(by)
                .build());
        auditService.recordCreate(AuditEntityType.VISA_TYPE, created.getId(), name);
        return toResponse(created);
    }

    @Transactional
    public VisaTypeResponse update(String id, VisaTypeRequest request) {
        VisaType existing = active(id);
        String name = request.getName().trim();
        List<String> countries = countriesOf(request.getScope(), request.getCountries());
        rejectTakenName(repository.findAllByOrderBySortOrderAscNameAsc(), name, id);

        List<AuditChange> changes = new ArrayList<>();
        String oldName = existing.getName();
        if (!name.equals(oldName)) {
            changes.add(change("name", oldName, name));
            renameOnFields(oldName, name);
        }
        if (request.getScope() != existing.getScope()) {
            changes.add(change("scope", existing.getScope(), request.getScope()));
        }
        List<String> beforeCountries = existing.getCountries() == null ? List.of() : existing.getCountries();
        List<String> afterCountries = countries == null ? List.of() : countries;
        if (!beforeCountries.equals(afterCountries)) {
            changes.add(change("countries", String.join(", ", beforeCountries), String.join(", ", afterCountries)));
        }

        existing.setName(name);
        existing.setScope(request.getScope());
        existing.setCountries(countries);
        existing.setUpdatedAt(LocalDateTime.now());
        existing.setUpdatedBy(SecurityContextUtil.getCurrentUserId().orElse(null));
        repository.save(existing);
        auditService.recordUpdate(AuditEntityType.VISA_TYPE, id, name, changes);
        return toResponse(existing);
    }

    @Transactional
    public void delete(String id) {
        VisaType existing = active(id);
        existing.setActive(false);
        existing.setUpdatedAt(LocalDateTime.now());
        existing.setUpdatedBy(SecurityContextUtil.getCurrentUserId().orElse(null));
        repository.save(existing);
        auditService.recordDelete(AuditEntityType.VISA_TYPE, id, existing.getName(),
                List.of(change("active", true, false)));
    }

    static boolean appliesTo(VisaType type, String country) {
        return type.getScope() == VisaTypeScope.ALL
                || type.getCountries().stream().anyMatch(c -> c.equalsIgnoreCase(country));
    }

    private void renameOnFields(String oldName, String newName) {
        for (VisaField field : visaFieldRepository.findAll()) {
            List<String> types = field.getVisaTypes();
            if (types != null && types.stream().anyMatch(t -> t.equalsIgnoreCase(oldName))) {
                field.setVisaTypes(types.stream()
                        .map(t -> t.equalsIgnoreCase(oldName) ? newName : t)
                        .toList());
                visaFieldRepository.save(field);
            }
        }
    }

    private VisaType active(String id) {
        return repository.findById(id).filter(VisaType::isActive)
                .orElseThrow(() -> new NotFoundException("Visa type not found"));
    }

    private static List<String> countriesOf(VisaTypeScope scope, List<String> raw) {
        if (scope == VisaTypeScope.ALL) {
            return null;
        }
        List<String> countries = raw == null ? List.of() : raw.stream().map(c -> c == null ? "" : c.trim()).toList();
        if (countries.isEmpty() || countries.size() > MAX_COUNTRIES) {
            throw new FieldValidationException("countries", "Select 1 to " + MAX_COUNTRIES + " countries");
        }
        Set<String> seen = new HashSet<>();
        for (String c : countries) {
            if (c.isEmpty() || c.length() > MAX_COUNTRY_LENGTH) {
                throw new FieldValidationException("countries", "Each country must be 1 to " + MAX_COUNTRY_LENGTH + " characters");
            }
            if (!seen.add(c.toLowerCase(Locale.ROOT))) {
                throw new FieldValidationException("countries", "Country \"" + c + "\" is listed twice");
            }
        }
        return new ArrayList<>(countries);
    }

    private static void rejectTakenName(List<VisaType> all, String name, String exceptId) {
        boolean taken = all.stream().anyMatch(t -> t.isActive() && !t.getId().equals(exceptId) && t.getName().equalsIgnoreCase(name));
        if (taken) {
            throw new BookingConflictException("VISA_TYPE_EXISTS", "A visa type named \"" + name + "\" already exists", Map.of());
        }
    }

    private static AuditChange change(String field, Object from, Object to) {
        return AuditChange.builder().field(field).oldValue(String.valueOf(from)).newValue(String.valueOf(to)).build();
    }

    static VisaTypeResponse toResponse(VisaType t) {
        return VisaTypeResponse.builder()
                .id(t.getId())
                .name(t.getName())
                .scope(t.getScope())
                .countries(t.getCountries() == null ? List.of() : t.getCountries())
                .sortOrder(t.getSortOrder())
                .active(t.isActive())
                .build();
    }
}
