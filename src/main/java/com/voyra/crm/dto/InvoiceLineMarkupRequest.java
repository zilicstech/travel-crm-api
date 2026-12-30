package com.voyra.crm.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;

@Data
@Schema(description = "The markup of a draft invoice line's voucher: a flat amount over its cost, in the base currency")
public class InvoiceLineMarkupRequest {

    @NotNull(message = "Enter the markup")
    @DecimalMin(value = "0", message = "The markup can't be negative")
    @Digits(integer = 12, fraction = 2, message = "Enter a markup of 0 or more, with at most 2 decimals")
    @Schema(description = "Base-currency amount above the voucher's cost", example = "500.00")
    private BigDecimal markup;
}
