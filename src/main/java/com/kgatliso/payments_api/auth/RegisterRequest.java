package com.kgatliso.payments_api.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
        @NotBlank @Email @Size(max = 254)
        String email,

        @NotBlank @Size(max = 100)
        String fullName,

        @NotBlank @Size(min = 8, max = 72, message = "must be between 8 and 72 characters")
        String password
) {
}