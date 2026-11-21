package com.taskboard.security;

import com.taskboard.model.entity.User;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collection;
import java.util.List;

/**
 * UserPrincipal implementing UserDetails for Spring Security.
 * Represents an authenticated user with authorities.
 *
 * <p>A record rather than a bean: the principal sitting in the security context must not be
 * mutable. {@code isAccountNonExpired}, {@code isAccountNonLocked} and
 * {@code isCredentialsNonExpired} are inherited from {@link UserDetails}, which defaults them all
 * to {@code true}.
 */
public record UserPrincipal(
        Long id,
        String username,
        String email,
        String password,
        boolean active,
        Collection<? extends GrantedAuthority> authorities
) implements UserDetails {

    /**
     * Create UserPrincipal from User entity, carrying the password hash.
     *
     * <p>Only for the password-login path, where {@code DaoAuthenticationProvider} needs the hash
     * to compare against. Everything else should use {@link #withoutCredentials(User)} so the hash
     * never reaches the security context.
     *
     * @param user the user entity
     * @return UserPrincipal instance
     */
    public static UserPrincipal create(User user) {
        return new UserPrincipal(
                user.getId(),
                user.getUsername(),
                user.getEmail(),
                user.getPassword(),
                user.isActive(),
                authoritiesOf(user)
        );
    }

    /**
     * Create UserPrincipal from User entity with no password hash.
     *
     * <p>Used once a request is already authenticated (a verified JWT, a STOMP session), where the
     * hash would only sit in the security context waiting to be leaked by a log line or a
     * serialized session. A record cannot implement {@code CredentialsContainer} usefully, since
     * its {@code eraseCredentials()} returns void and the fields are final, so the hash is left
     * out at construction instead.
     *
     * @param user the user entity
     * @return UserPrincipal instance whose {@code password} is {@code null}
     */
    public static UserPrincipal withoutCredentials(User user) {
        return new UserPrincipal(
                user.getId(),
                user.getUsername(),
                user.getEmail(),
                null,
                user.isActive(),
                authoritiesOf(user)
        );
    }

    private static List<GrantedAuthority> authoritiesOf(User user) {
        return user.getRoles().stream()
                .map(role -> (GrantedAuthority) new SimpleGrantedAuthority(role.getName().name()))
                .toList();
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return authorities;
    }

    @Override
    public String getPassword() {
        return password;
    }

    @Override
    public String getUsername() {
        return username;
    }

    @Override
    public boolean isEnabled() {
        return active;
    }
}
