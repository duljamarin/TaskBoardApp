package com.taskboard.model.dto.response;

import java.util.List;

/**
 * DTO for authentication response containing JWT tokens.
 */
public record AuthResponse(
        String accessToken,
        String refreshToken,
        String tokenType,
        Long userId,
        String username,
        String email,
        List<String> roles
) {

    private static final String BEARER = "Bearer";

    public AuthResponse {
        tokenType = tokenType == null ? BEARER : tokenType;
        roles = roles == null ? List.of() : List.copyOf(roles);
    }

    /**
     * Build a response with the default {@code Bearer} token type.
     */
    public AuthResponse(String accessToken, String refreshToken, Long userId,
                        String username, String email, List<String> roles) {
        this(accessToken, refreshToken, BEARER, userId, username, email, roles);
    }
}
