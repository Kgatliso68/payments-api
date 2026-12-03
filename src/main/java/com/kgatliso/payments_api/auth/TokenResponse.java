package com.kgatliso.payments_api.auth;

public record TokenResponse(String accessToken, String tokenType, long expiresInSeconds) {
}
