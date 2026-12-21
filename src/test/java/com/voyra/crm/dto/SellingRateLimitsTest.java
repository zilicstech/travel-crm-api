package com.voyra.crm.dto;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/** A selling rate stored as 0 broke the draft invoice, and a huge one made it an invoice of nothing (regression 2026-12-22). */
class SellingRateLimitsTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @ParameterizedTest
    @CsvSource({"0.000001,true", "83.37,true", "99999.999999,true", "0,false", "-1,false", "0.0000001,false", "100000,false"})
    void theRateFitsItsColumnAndLeavesAPrice(BigDecimal rate, boolean accepted) {
        BookingDocumentCreateRequest request = new BookingDocumentCreateRequest();
        request.setSellingRate(rate);
        assertThat(validator.validate(request).stream().noneMatch(v -> v.getPropertyPath().toString().equals("sellingRate"))).isEqualTo(accepted);
    }
}
