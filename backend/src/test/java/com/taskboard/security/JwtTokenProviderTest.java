package com.taskboard.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link JwtTokenProvider}.
 *
 * <p>The provider takes its secret and TTLs through the constructor, so no field injection or
 * {@code init()} call is needed — the tests build it the way the Spring context does, with the
 * secret from {@code application-test.yml}.
 */
@ExtendWith(MockitoExtension.class)
class JwtTokenProviderTest {

    /** The same test-only key {@code application-test.yml} feeds the context. */
    private static final String SECRET =
            "TestOnlySecretKeyForJWTTokenGenerationThatIsAtLeast256BitsLongForHS256Algorithm";

    private static final String OTHER_SECRET =
            "ACompletelyDifferentSecretKeyThatIsAlsoAtLeast256BitsLongForHS256Algorithm";

    private static final long ACCESS_TTL_MS = 1_800_000L;
    private static final long REFRESH_TTL_MS = 86_400_000L;

    @Mock
    private Authentication authentication;

    private JwtTokenProvider tokenProvider;
    private UserPrincipal principal;

    @BeforeEach
    void setUp() {
        tokenProvider = new JwtTokenProvider(SECRET, ACCESS_TTL_MS, REFRESH_TTL_MS);
        principal = new UserPrincipal(
                42L,
                "testuser",
                "test@example.com",
                null,
                true,
                List.of((GrantedAuthority) new SimpleGrantedAuthority("ROLE_USER"),
                        new SimpleGrantedAuthority("ROLE_ADMIN")));
    }

    // --- constructor ---

    @Test
    void constructor_WithSecretShorterThan256Bits_ShouldThrowIllegalStateException() {
        assertThatThrownBy(() -> new JwtTokenProvider("tooShort", ACCESS_TTL_MS, REFRESH_TTL_MS))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least 256 bits");
    }

    // --- generateToken (access) ---

    @Test
    void generateToken_ShouldProduceAccessTokenCarryingSubjectAndClaims() {
        String token = accessToken();

        Claims claims = tokenProvider.parse(token, TokenType.ACCESS).orElseThrow();

        assertThat(tokenProvider.userIdOf(claims)).contains(42L);
        assertThat(claims.get("username", String.class)).isEqualTo("testuser");
        assertThat(claims.get("email", String.class)).isEqualTo("test@example.com");
        assertThat(claims.get("roles", String.class)).isEqualTo("ROLE_USER,ROLE_ADMIN");
        assertThat(claims.get("typ", String.class)).isEqualTo(TokenType.ACCESS.claimValue());
    }

    @Test
    void generateToken_ShouldExpireAfterTheConfiguredAccessTtl() {
        Claims claims = tokenProvider.parse(accessToken(), TokenType.ACCESS).orElseThrow();

        long lifetimeMs = claims.getExpiration().getTime() - claims.getIssuedAt().getTime();

        // JWT timestamps are second-granular, so allow a second of rounding.
        assertThat(lifetimeMs).isCloseTo(ACCESS_TTL_MS, within(1_000L));
    }

    // --- generateRefreshToken ---

    @Test
    void generateRefreshToken_ShouldProduceRefreshTokenWithSubjectOnly() {
        String token = refreshToken();

        Claims claims = tokenProvider.parse(token, TokenType.REFRESH).orElseThrow();

        assertThat(tokenProvider.userIdOf(claims)).contains(42L);
        assertThat(claims.get("typ", String.class)).isEqualTo(TokenType.REFRESH.claimValue());

        // A refresh token is only ever exchanged for a new access token, so it deliberately carries
        // no identity details that would have to be kept in step with the user record.
        assertThat(claims.get("username", String.class)).isNull();
        assertThat(claims.get("roles", String.class)).isNull();
    }

    @Test
    void generateRefreshToken_ShouldExpireAfterTheConfiguredRefreshTtl() {
        Claims claims = tokenProvider.parse(refreshToken(), TokenType.REFRESH).orElseThrow();

        long lifetimeMs = claims.getExpiration().getTime() - claims.getIssuedAt().getTime();

        assertThat(lifetimeMs).isCloseTo(REFRESH_TTL_MS, within(1_000L));
    }

    // --- parse: token kind ---

    /**
     * The whole point of the {@code typ} claim: a refresh token is long-lived, so accepting one as
     * a bearer token on the API would silently extend every session to the refresh TTL.
     */
    @Test
    void parse_RefreshTokenExpectingAccess_ShouldReturnEmpty() {
        assertThat(tokenProvider.parse(refreshToken(), TokenType.ACCESS)).isEmpty();
    }

    @Test
    void parse_AccessTokenExpectingRefresh_ShouldReturnEmpty() {
        assertThat(tokenProvider.parse(accessToken(), TokenType.REFRESH)).isEmpty();
    }

    @Test
    void parse_TokenWithoutTypeClaim_ShouldReturnEmpty() {
        String untyped = Jwts.builder()
                .subject("42")
                .signWith(keyFor(SECRET))
                .compact();

        assertThat(tokenProvider.parse(untyped, TokenType.ACCESS)).isEmpty();
    }

    // --- parse: malformed, expired, foreign signature ---

    @Test
    void parse_MalformedToken_ShouldReturnEmpty() {
        assertThat(tokenProvider.parse("not.a.valid.jwt", TokenType.ACCESS)).isEmpty();
    }

    @Test
    void parse_EmptyToken_ShouldReturnEmpty() {
        assertThat(tokenProvider.parse("", TokenType.ACCESS)).isEmpty();
    }

    @Test
    void parse_NullToken_ShouldReturnEmpty() {
        assertThat(tokenProvider.parse(null, TokenType.ACCESS)).isEmpty();
    }

    @Test
    void parse_ExpiredToken_ShouldReturnEmpty() {
        // A negative TTL puts the expiry before the issue time, which is what an expired token
        // looks like to the parser.
        JwtTokenProvider expiringProvider = new JwtTokenProvider(SECRET, -60_000L, -60_000L);
        when(authentication.getPrincipal()).thenReturn(principal);

        String expired = expiringProvider.generateToken(authentication);

        assertThat(tokenProvider.parse(expired, TokenType.ACCESS)).isEmpty();
    }

    /**
     * A forged token must be rejected the same way as any other unusable one — an empty Optional,
     * not an exception escaping the method.
     *
     * <p>This regressed once already: the catch clause named {@code SecurityException}, and with
     * only {@code io.jsonwebtoken.*} imported that resolves to {@link java.lang.SecurityException},
     * which jjwt never throws. {@code AuthService.refreshAccessToken} depends on the empty Optional
     * to raise {@code BadCredentialsException}, and nothing maps {@code JwtException} to a response,
     * so a forged refresh token answered 500 instead of 401.
     */
    @Test
    void parse_TokenSignedWithAnotherSecret_ShouldReturnEmpty() {
        JwtTokenProvider foreignProvider =
                new JwtTokenProvider(OTHER_SECRET, ACCESS_TTL_MS, REFRESH_TTL_MS);
        when(authentication.getPrincipal()).thenReturn(principal);
        String foreignToken = foreignProvider.generateToken(authentication);

        assertThat(tokenProvider.parse(foreignToken, TokenType.ACCESS)).isEmpty();
    }

    /**
     * A tampered payload surfaces as a signature mismatch too, and must also be rejected rather than
     * thrown — this is the path an attacker actually exercises.
     */
    @Test
    void parse_TokenWithATamperedPayload_ShouldReturnEmpty() {
        when(authentication.getPrincipal()).thenReturn(principal);
        String token = tokenProvider.generateToken(authentication);

        String[] parts = token.split("\\.");
        String forgedPayload = Base64.getUrlEncoder().withoutPadding().encodeToString(
                ("{\"sub\":\"999\",\"typ\":\"" + TokenType.ACCESS.claimValue() + "\"}")
                        .getBytes(StandardCharsets.UTF_8));
        String tampered = parts[0] + "." + forgedPayload + "." + parts[2];

        assertThat(tokenProvider.parse(tampered, TokenType.ACCESS)).isEmpty();
    }

    // --- userIdOf ---

    @Test
    void userIdOf_WithNonNumericSubject_ShouldReturnEmpty() {
        String oddToken = Jwts.builder()
                .subject("not-a-number")
                .claim("typ", TokenType.ACCESS.claimValue())
                .signWith(keyFor(SECRET))
                .compact();
        Claims claims = tokenProvider.parse(oddToken, TokenType.ACCESS).orElseThrow();

        assertThat(tokenProvider.userIdOf(claims)).isEmpty();
    }

    // --- helpers ---

    private String accessToken() {
        when(authentication.getPrincipal()).thenReturn(principal);
        return tokenProvider.generateToken(authentication);
    }

    private String refreshToken() {
        when(authentication.getPrincipal()).thenReturn(principal);
        return tokenProvider.generateRefreshToken(authentication);
    }

    private static SecretKey keyFor(String secret) {
        return Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }
}
