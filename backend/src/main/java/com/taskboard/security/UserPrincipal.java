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
        Boolean active,
        Collection<? extends GrantedAuthority> authorities
) implements UserDetails {

    /**
     * Create UserPrincipal from User entity.
     *
     * @param user the user entity
     * @return UserPrincipal instance
     */
    public static UserPrincipal create(User user) {
        List<GrantedAuthority> authorities = user.getRoles().stream()
                .map(role -> (GrantedAuthority) new SimpleGrantedAuthority(role.getName().name()))
                .toList();

        return new UserPrincipal(
                user.getId(),
                user.getUsername(),
                user.getEmail(),
                user.getPassword(),
                user.getActive(),
                authorities
        );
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
        return active != null && active;
    }
}
