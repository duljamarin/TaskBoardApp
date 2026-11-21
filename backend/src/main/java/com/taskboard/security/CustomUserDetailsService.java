package com.taskboard.security;

import com.taskboard.model.entity.User;
import com.taskboard.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Custom UserDetailsService implementation for loading user-specific data.
 * Used by Spring Security for authentication.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CustomUserDetailsService implements UserDetailsService {

    private final UserRepository userRepository;

    /**
     * Load a user for password authentication. The returned principal carries the password hash,
     * which {@code DaoAuthenticationProvider} needs.
     */
    @Override
    @Transactional(readOnly = true)
    public UserPrincipal loadUserByUsername(String username) throws UsernameNotFoundException {
        log.debug("Loading user by username: {}", username);

        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new UsernameNotFoundException(
                        "User not found with username: " + username));

        return UserPrincipal.create(user);
    }

    /**
     * Load a user by id for an already-authenticated request (verified JWT, STOMP session).
     *
     * <p>The principal carries no password hash — see
     * {@link UserPrincipal#withoutCredentials(User)}.
     *
     * @param id the user ID
     * @return UserPrincipal instance
     */
    @Transactional(readOnly = true)
    public UserPrincipal loadUserById(Long id) {
        log.debug("Loading user by id: {}", id);

        User user = userRepository.findById(id)
                .orElseThrow(() -> new UsernameNotFoundException(
                        "User not found with id: " + id));

        return UserPrincipal.withoutCredentials(user);
    }
}
