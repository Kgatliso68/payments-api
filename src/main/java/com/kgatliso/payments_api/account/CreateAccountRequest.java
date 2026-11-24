package com.kgatliso.payments_api.account;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public record CreateAccountRequest(
        @NotBlank @Size(max = 100)
        String ownerName,

        @NotBlank @Pattern(regexp = "[A-Z]{3}", message = "must be a 3-letter code such as ZAR")
        String currency,

        @NotNull @DecimalMin("0.00") @Digits(integer = 17, fraction = 2)
        BigDecimal initialBalance
) {
}