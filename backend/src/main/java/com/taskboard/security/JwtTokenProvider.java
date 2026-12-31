package com.taskboard.security;

import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * JWT Token Provider for generating and validating JWT tokens.
 *
 * <p>Access and refresh tokens are distinguished by a {@code typ} claim and callers must say
 * which kind they expect — see {@link TokenType}.
 */
@Slf4j
@Component
public class JwtTokenProvider {

    /** Claim carrying the {@link TokenType}. */
    private static final String TYPE_CLAIM = "typ";

    private final SecretKey secretKey;
    private final long jwtExpirationMs;
    private final long refreshExpirationMs;

    public JwtTokenProvider(
            @Value("${app.jwt.secret}") String jwtSecret,
            @Value("${app.jwt.expiration-ms}") long jwtExpirationMs,
            @Value("${app.jwt.refresh-expiration-ms}") long refreshExpirationMs) {
        byte[] keyBytes = jwtSecret.getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length < 32) {
            throw new IllegalStateException(
                "JWT secret must be at least 256 bits (32 bytes) for HS256. Current length: "
                + keyBytes.length + " bytes. Set a stronger APP_JWT_SECRET environment variable.");
        }
        this.secretKey = Keys.hmacShaKeyFor(keyBytes);
        this.jwtExpirationMs = jwtExpirationMs;
        this.refreshExpirationMs = refreshExpirationMs;
        log.info("JWT token provider initialized (access TTL={}ms, refresh TTL={}ms)",
                jwtExpirationMs, refreshExpirationMs);
    }

    /**
     * Generate an access token from an authentication.
     *
     * @param authentication the authentication object
     * @return JWT access token string
     */
    public String generateToken(Authentication authentication) {
        UserPrincipal userPrincipal = (UserPrincipal) authentication.getPrincipal();

        Date now = new Date();
        Date expiryDate = new Date(now.getTime() + jwtExpirationMs);

        String roles = userPrincipal.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.joining(","));

        return Jwts.builder()
                .subject(Long.toString(userPrincipal.id()))
                .claim(TYPE_CLAIM, TokenType.ACCESS.claimValue())
                .claim("username", userPrincipal.getUsername())
                .claim("email", userPrincipal.email())
                .claim("roles", roles)
                .issuedAt(now)
                .expiration(expiryDate)
                .signWith(secretKey)
                .compact();
    }

    /**
     * Generate a refresh token.
     *
     * @param authentication the authentication object
     * @return refresh token string
     */
    public String generateRefreshToken(Authentication authentication) {
        UserPrincipal userPrincipal = (UserPrincipal) authentication.getPrincipal();

        Date now = new Date();
        Date expiryDate = new Date(now.getTime() + refreshExpirationMs);

        return Jwts.builder()
                .subject(Long.toString(userPrincipal.id()))
                .claim(TYPE_CLAIM, TokenType.REFRESH.claimValue())
                .issuedAt(now)
                .expiration(expiryDate)
                .signWith(secretKey)
                .compact();
    }

    /**
     * Parse and verify a token, requiring it to be of the given kind.
     *
     * <p>A single parse, so callers do not verify the signature twice to read one claim.
     *
     * @return the claims, or empty if the token is unreadable, expired, or of the wrong kind
     */
    public Optional<Claims> parse(String token, TokenType expectedType) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(secretKey)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();

            String actualType = claims.get(TYPE_CLAIM, String.class);
            if (!expectedType.claimValue().equals(actualType)) {
                log.debug("Rejected token: expected typ={} but found typ={}",
                        expectedType.claimValue(), actualType);
                return Optional.empty();
            }
            return Optional.of(claims);
        } catch (SignatureException ex) {
            // io.jsonwebtoken.SignatureException, and so also its io.jsonwebtoken.security subclass,
            // which is what jjwt actually throws for a bad signature. This clause previously named
            // SecurityException, but io.jsonwebtoken has no such type — only
            // io.jsonwebtoken.security.SecurityException, which the wildcard import above does not
            // reach — so it bound java.lang.SecurityException and never matched. A forged token
            // escaped this method instead of being reported as unreadable.
            log.debug("Invalid JWT signature: {}", ex.getMessage());
        } catch (MalformedJwtException ex) {
            log.debug("Invalid JWT token: {}", ex.getMessage());
        } catch (ExpiredJwtException ex) {
            log.debug("Expired JWT token: {}", ex.getMessage());
        } catch (UnsupportedJwtException ex) {
            log.debug("Unsupported JWT token: {}", ex.getMessage());
        } catch (JwtException ex) {
            // Backstop for the rest of the hierarchy. Callers treat an empty Optional as "reject",
            // and nothing maps JwtException to a response, so anything escaping here becomes a 500
            // on what is really an invalid-credentials path.
            log.debug("Rejected JWT token: {}", ex.getMessage());
        } catch (IllegalArgumentException ex) {
            log.debug("JWT claims string is empty: {}", ex.getMessage());
        }
        return Optional.empty();
    }

    /**
     * The user id a verified token belongs to.
     *
     * @return the user id, or empty if the subject is not a number
     */
    public Optional<Long> userIdOf(Claims claims) {
        try {
            return Optional.of(Long.parseLong(claims.getSubject()));
        } catch (NumberFormatException ex) {
            log.debug("JWT subject is not a user id: {}", claims.getSubject());
            return Optional.empty();
        }
    }
}
