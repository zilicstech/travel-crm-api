package com.voyra.crm.service;

import com.voyra.crm.dto.VisaReminderResponse;
import com.voyra.crm.entity.Visa;
import com.voyra.crm.entity.VisaField;
import com.voyra.crm.enums.VisaFieldScope;
import com.voyra.crm.repository.VisaFieldRepository;
import com.voyra.crm.repository.VisaRepository;
import com.voyra.crm.repository.spec.VisaSpecifications;
import com.voyra.crm.security.CustomUserPrincipal;
import com.voyra.crm.security.SecurityContextUtil;
import com.voyra.crm.util.FinancialYear;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The dashboard's visa reminders: every case (the caller's own, for an agent) whose value of a Date field marked
 * "Remind a day before" is today or tomorrow (India dates), one row per case and field. Rejected cases are left out.
 */
@Service
@RequiredArgsConstructor
public class VisaReminderService {

    private final VisaFieldRepository fieldRepository;
    private final VisaRepository visaRepository;
    Clock clock = Clock.systemUTC();

    @Transactional(readOnly = true)
    public List<VisaReminderResponse> due() {
        List<VisaField> fields = fieldRepository.findByActiveTrueAndRemindBeforeTrue();
        if (fields.isEmpty()) {
            return List.of();
        }
        LocalDate today = FinancialYear.dateOf(clock.instant());
        String from = today.toString();
        String to = today.plusDays(1).toString();
        CustomUserPrincipal principal = SecurityContextUtil.getCurrentUserOrThrow();
        List<Visa> visas = visaRepository.findAll(VisaSpecifications.anyDateBetween(
                fields.stream().map(VisaField::getId).toList(), from, to, principal.isAgent() ? principal.userId() : null));
        List<VisaReminderResponse> rows = new ArrayList<>();
        for (Visa visa : visas) {
            for (VisaField field : fields) {
                String value = visa.getFieldValues().get(field.getId());
                if (value != null && value.compareTo(from) >= 0 && value.compareTo(to) <= 0 && asks(field, visa)) {
                    rows.add(VisaReminderResponse.builder()
                            .visaId(visa.getId()).caseNo(visa.getCaseNo()).memberName(visa.getMemberName())
                            .clientName(visa.getClientName()).passportNumber(visa.getPassportNumber())
                            .country(visa.getCountry()).visaType(visa.getVisaType())
                            .fieldLabel(field.getLabel()).date(LocalDate.parse(value))
                            .build());
                }
            }
        }
        rows.sort(Comparator.comparing(VisaReminderResponse::getDate).thenComparing(VisaReminderResponse::getCaseNo));
        return rows;
    }

    /** The field is still one this case asks: common, or of its country and visa type. */
    private static boolean asks(VisaField field, Visa visa) {
        return (field.getScope() == VisaFieldScope.COMMON || field.getCountry().equalsIgnoreCase(visa.getCountry()))
                && VisaFieldService.matchesVisaType(field, visa.getVisaType());
    }
}
