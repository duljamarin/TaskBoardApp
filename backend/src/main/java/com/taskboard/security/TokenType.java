package com.taskboard.security;

/**
 * The two kinds of JWT this application issues.
 *
 * <p>Both are signed with the same key, so the kind travels in the {@code typ} claim and is
 * checked on every use. Without it a long-lived refresh token would be accepted as a bearer
 * token on every API, and an access token would be accepted at {@code /auth/refresh}.
 */
public enum TokenType {

    ACCESS("access"),
    REFRESH("refresh");

    private final String claimValue;

    TokenType(String claimValue) {
        this.claimValue = claimValue;
    }

    public String claimValue() {
        return claimValue;
    }
}
