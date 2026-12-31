package com.taskboard.service;

import com.taskboard.exception.ResourceNotFoundException;
import com.taskboard.model.dto.request.LoginRequest;
import com.taskboard.model.dto.request.RegisterRequest;
import com.taskboard.model.dto.response.AuthResponse;
import com.taskboard.model.entity.Role;
import com.taskboard.model.entity.User;
import com.taskboard.repository.RoleRepository;
import com.taskboard.repository.UserRepository;
import com.taskboard.security.JwtTokenProvider;
import com.taskboard.security.TokenType;
import com.taskboard.security.UserPrincipal;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private AuthenticationManager authenticationManager;

    @Mock
    private UserRepository userRepository;

    @Mock
    private RoleRepository roleRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private JwtTokenProvider tokenProvider;

    @Mock
    private Authentication authentication;

    @Mock
    private Claims claims;

    @InjectMocks
    private AuthService authService;

    @Captor
    private ArgumentCaptor<Authentication> authenticationCaptor;

    @Captor
    private ArgumentCaptor<User> userCaptor;

    private User testUser;
    private Role roleUser;

    @BeforeEach
    void setUp() {
        roleUser = Role.builder()
                .id(1L)
                .name(Role.RoleName.ROLE_USER)
                .build();

        Set<Role> roles = new HashSet<>();
        roles.add(roleUser);

        testUser = User.builder()
                .id(1L)
                .username("testuser")
                .email("test@example.com")
                .password("hashed-password")
                .fullName("Test User")
                .active(true)
                .roles(roles)
                .build();
    }

    @AfterEach
    void clearSecurityContext() {
        // login() installs the authentication, which would otherwise leak into later tests.
        SecurityContextHolder.clearContext();
    }

    // --- login ---

    @Test
    void login_WithValidCredentials_ShouldReturnTokensAndUserInfo() {
        when(authenticationManager.authenticate(any(Authentication.class))).thenReturn(authentication);
        when(tokenProvider.generateToken(authentication)).thenReturn("access-token");
        when(tokenProvider.generateRefreshToken(authentication)).thenReturn("refresh-token");
        when(userRepository.findByUsername("testuser")).thenReturn(Optional.of(testUser));

        AuthResponse result = authService.login(new LoginRequest("testuser", "password123"));

        assertThat(result.accessToken()).isEqualTo("access-token");
        assertThat(result.refreshToken()).isEqualTo("refresh-token");
        assertThat(result.tokenType()).isEqualTo("Bearer");
        assertThat(result.userId()).isEqualTo(1L);
        assertThat(result.username()).isEqualTo("testuser");
        assertThat(result.email()).isEqualTo("test@example.com");
        assertThat(result.roles()).containsExactly("ROLE_USER");
    }

    @Test
    void login_ShouldAuthenticateWithTheSubmittedCredentials() {
        when(authenticationManager.authenticate(any(Authentication.class))).thenReturn(authentication);
        when(userRepository.findByUsername("testuser")).thenReturn(Optional.of(testUser));

        authService.login(new LoginRequest("testuser", "password123"));

        verify(authenticationManager).authenticate(authenticationCaptor.capture());
        assertThat(authenticationCaptor.getValue().getPrincipal()).isEqualTo("testuser");
        assertThat(authenticationCaptor.getValue().getCredentials()).isEqualTo("password123");
    }

    @Test
    void login_ShouldPopulateTheSecurityContext() {
        when(authenticationManager.authenticate(any(Authentication.class))).thenReturn(authentication);
        when(userRepository.findByUsername("testuser")).thenReturn(Optional.of(testUser));

        authService.login(new LoginRequest("testuser", "password123"));

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(authentication);
    }

    @Test
    void login_WithBadCredentials_ShouldPropagateBadCredentialsException() {
        when(authenticationManager.authenticate(any(Authentication.class)))
                .thenThrow(new BadCredentialsException("Bad credentials"));

        assertThatThrownBy(() -> authService.login(new LoginRequest("testuser", "wrong-password")))
                .isInstanceOf(BadCredentialsException.class);

        verify(tokenProvider, never()).generateToken(any());
        verify(tokenProvider, never()).generateRefreshToken(any());
    }

    @Test
    void login_WithDisabledAccount_ShouldPropagateDisabledException() {
        when(authenticationManager.authenticate(any(Authentication.class)))
                .thenThrow(new DisabledException("User is disabled"));

        assertThatThrownBy(() -> authService.login(new LoginRequest("testuser", "password123")))
                .isInstanceOf(DisabledException.class);

        verify(userRepository, never()).findByUsername(anyString());
    }

    /**
     * The authenticated username no longer resolving to a row should not happen, but the service
     * answers with a 404-mapped exception rather than an authentication failure.
     */
    @Test
    void login_WhenAuthenticatedUserRowIsMissing_ShouldThrowResourceNotFoundException() {
        when(authenticationManager.authenticate(any(Authentication.class))).thenReturn(authentication);
        when(userRepository.findByUsername("ghost")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.login(new LoginRequest("ghost", "password123")))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("User not found");
    }

    // --- register ---

    @Test
    void register_WithNewCredentials_ShouldCreateUserAndReturnTokens() {
        RegisterRequest request = new RegisterRequest(
                "newuser", "new@example.com", "password123", "New User");

        when(userRepository.existsByUsername("newuser")).thenReturn(false);
        when(userRepository.existsByEmail("new@example.com")).thenReturn(false);
        when(passwordEncoder.encode("password123")).thenReturn("encoded-password");
        when(roleRepository.findByName(Role.RoleName.ROLE_USER)).thenReturn(Optional.of(roleUser));
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
            User saved = invocation.getArgument(0);
            saved.setId(7L);
            return saved;
        });
        when(authenticationManager.authenticate(any(Authentication.class))).thenReturn(authentication);
        when(tokenProvider.generateToken(authentication)).thenReturn("access-token");
        when(tokenProvider.generateRefreshToken(authentication)).thenReturn("refresh-token");

        AuthResponse result = authService.register(request);

        assertThat(result.userId()).isEqualTo(7L);
        assertThat(result.username()).isEqualTo("newuser");
        assertThat(result.email()).isEqualTo("new@example.com");
        assertThat(result.accessToken()).isEqualTo("access-token");
        assertThat(result.refreshToken()).isEqualTo("refresh-token");
        assertThat(result.roles()).containsExactly("ROLE_USER");
    }

    @Test
    void register_ShouldStoreTheEncodedPasswordAndDefaultRole() {
        RegisterRequest request = new RegisterRequest(
                "newuser", "new@example.com", "password123", "New User");

        when(userRepository.existsByUsername("newuser")).thenReturn(false);
        when(userRepository.existsByEmail("new@example.com")).thenReturn(false);
        when(passwordEncoder.encode("password123")).thenReturn("encoded-password");
        when(roleRepository.findByName(Role.RoleName.ROLE_USER)).thenReturn(Optional.of(roleUser));
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(authenticationManager.authenticate(any(Authentication.class))).thenReturn(authentication);

        authService.register(request);

        verify(userRepository).save(userCaptor.capture());
        User saved = userCaptor.getValue();
        assertThat(saved.getPassword()).isEqualTo("encoded-password");
        assertThat(saved.isActive()).isTrue();
        assertThat(saved.getRoles()).containsExactly(roleUser);
    }

    @Test
    void register_ShouldAutoLoginWithTheSubmittedCredentials() {
        RegisterRequest request = new RegisterRequest(
                "newuser", "new@example.com", "password123", "New User");

        when(userRepository.existsByUsername("newuser")).thenReturn(false);
        when(userRepository.existsByEmail("new@example.com")).thenReturn(false);
        when(roleRepository.findByName(Role.RoleName.ROLE_USER)).thenReturn(Optional.of(roleUser));
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(authenticationManager.authenticate(any(Authentication.class))).thenReturn(authentication);

        authService.register(request);

        verify(authenticationManager).authenticate(authenticationCaptor.capture());
        assertThat(authenticationCaptor.getValue().getPrincipal()).isEqualTo("newuser");
        assertThat(authenticationCaptor.getValue().getCredentials()).isEqualTo("password123");
    }

    /**
     * A duplicate username is a conflict, but the service raises a bare
     * {@link IllegalArgumentException}, which {@code GlobalExceptionHandler} does not map — so the
     * client sees HTTP 500 rather than 409. Asserted as it behaves today; see the accompanying
     * report.
     */
    @Test
    void register_WithDuplicateUsername_ShouldThrowIllegalArgumentException() {
        RegisterRequest request = new RegisterRequest(
                "testuser", "new@example.com", "password123", "New User");

        when(userRepository.existsByUsername("testuser")).thenReturn(true);

        assertThatThrownBy(() -> authService.register(request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Username already exists");

        verify(userRepository, never()).existsByEmail(anyString());
        verify(userRepository, never()).save(any());
        verify(authenticationManager, never()).authenticate(any());
    }

    /** Same bare {@link IllegalArgumentException} as the duplicate-username path. */
    @Test
    void register_WithDuplicateEmail_ShouldThrowIllegalArgumentException() {
        RegisterRequest request = new RegisterRequest(
                "newuser", "test@example.com", "password123", "New User");

        when(userRepository.existsByUsername("newuser")).thenReturn(false);
        when(userRepository.existsByEmail("test@example.com")).thenReturn(true);

        assertThatThrownBy(() -> authService.register(request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Email already exists");

        verify(userRepository, never()).save(any());
        verify(authenticationManager, never()).authenticate(any());
    }

    @Test
    void register_WhenDefaultRoleIsMissing_ShouldThrowResourceNotFoundException() {
        RegisterRequest request = new RegisterRequest(
                "newuser", "new@example.com", "password123", "New User");

        when(userRepository.existsByUsername("newuser")).thenReturn(false);
        when(userRepository.existsByEmail("new@example.com")).thenReturn(false);
        when(roleRepository.findByName(Role.RoleName.ROLE_USER)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.register(request))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Role not found");

        verify(userRepository, never()).save(any());
    }

    // --- refreshAccessToken ---

    @Test
    void refreshAccessToken_WithValidRefreshToken_ShouldReturnNewAccessToken() {
        when(tokenProvider.parse("refresh-token", TokenType.REFRESH)).thenReturn(Optional.of(claims));
        when(tokenProvider.userIdOf(claims)).thenReturn(Optional.of(1L));
        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));
        when(tokenProvider.generateToken(any(Authentication.class))).thenReturn("new-access-token");

        String result = authService.refreshAccessToken("refresh-token");

        assertThat(result).isEqualTo("new-access-token");
        // Refreshing mints an access token only; the refresh token keeps its original lifetime.
        verify(tokenProvider, never()).generateRefreshToken(any());
    }

    @Test
    void refreshAccessToken_ShouldRequireARefreshTypedToken() {
        when(tokenProvider.parse("refresh-token", TokenType.REFRESH)).thenReturn(Optional.of(claims));
        when(tokenProvider.userIdOf(claims)).thenReturn(Optional.of(1L));
        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));

        authService.refreshAccessToken("refresh-token");

        // Not TokenType.ACCESS: otherwise an access token could be replayed to mint fresh ones.
        verify(tokenProvider).parse("refresh-token", TokenType.REFRESH);
    }

    /**
     * The authentication handed to {@code generateToken} carries no password hash, so the hash
     * never reaches the security context on the refresh path.
     */
    @Test
    void refreshAccessToken_ShouldBuildPrincipalWithoutCredentials() {
        when(tokenProvider.parse("refresh-token", TokenType.REFRESH)).thenReturn(Optional.of(claims));
        when(tokenProvider.userIdOf(claims)).thenReturn(Optional.of(1L));
        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));

        authService.refreshAccessToken("refresh-token");

        verify(tokenProvider).generateToken(authenticationCaptor.capture());
        UserPrincipal principal = (UserPrincipal) authenticationCaptor.getValue().getPrincipal();
        assertThat(principal.password()).isNull();
        assertThat(principal.id()).isEqualTo(1L);
        assertThat(principal.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly("ROLE_USER");
    }

    @Test
    void refreshAccessToken_WithAnAccessToken_ShouldThrowBadCredentialsException() {
        when(tokenProvider.parse("access-token", TokenType.REFRESH)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.refreshAccessToken("access-token"))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessageContaining("Invalid refresh token");

        verify(userRepository, never()).findById(anyLong());
        verify(tokenProvider, never()).generateToken(any());
    }

    @Test
    void refreshAccessToken_WithNonNumericSubject_ShouldThrowBadCredentialsException() {
        when(tokenProvider.parse("refresh-token", TokenType.REFRESH)).thenReturn(Optional.of(claims));
        when(tokenProvider.userIdOf(claims)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.refreshAccessToken("refresh-token"))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessageContaining("Invalid refresh token");

        verify(userRepository, never()).findById(anyLong());
    }

    /** A deleted account gets the same answer as a forged token, not a 404. */
    @Test
    void refreshAccessToken_WithUnknownUser_ShouldThrowBadCredentialsException() {
        when(tokenProvider.parse("refresh-token", TokenType.REFRESH)).thenReturn(Optional.of(claims));
        when(tokenProvider.userIdOf(claims)).thenReturn(Optional.of(99L));
        when(userRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.refreshAccessToken("refresh-token"))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessageContaining("Invalid refresh token");

        verify(tokenProvider, never()).generateToken(any());
    }

    @Test
    void refreshAccessToken_WithDisabledUser_ShouldThrowDisabledException() {
        testUser.setActive(false);
        when(tokenProvider.parse("refresh-token", TokenType.REFRESH)).thenReturn(Optional.of(claims));
        when(tokenProvider.userIdOf(claims)).thenReturn(Optional.of(1L));
        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));

        assertThatThrownBy(() -> authService.refreshAccessToken("refresh-token"))
                .isInstanceOf(DisabledException.class)
                .hasMessageContaining("disabled");

        verify(tokenProvider, never()).generateToken(any());
    }
}
