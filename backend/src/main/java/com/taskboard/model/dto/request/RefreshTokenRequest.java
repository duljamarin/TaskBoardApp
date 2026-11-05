package com.taskboard.model.dto.request;

import jakarta.validation.constraints.NotBlank;

/**
 * DTO for token refresh request.
 */
public record RefreshTokenRequest(

        @NotBlank(message = "Refresh token is required")
        String refreshToken
) {
}
