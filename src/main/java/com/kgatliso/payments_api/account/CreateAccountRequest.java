package com.kgatliso.payments_api.account;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.math.BigDecimal;

public record CreateAccountRequest(
        @NotBlank @Pattern(regexp = "[A-Z]{3}", message = "must be a 3-letter code such as ZAR")
        String currency,

        @NotNull @DecimalMin("0.00") @DecimalMax("100000.00") @Digits(integer = 17, fraction = 2)
        BigDecimal initialBalance
) {
}