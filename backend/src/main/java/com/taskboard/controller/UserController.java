package com.taskboard.controller;

import com.taskboard.repository.UserRepository;
import com.taskboard.security.CurrentUser;
import com.taskboard.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * REST Controller for user profile and lookups.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/users")
@RequiredArgsConstructor
public class UserController {

    private final UserRepository userRepository;

    /**
     * List active users (id, username, fullName) for assignment dropdowns.
     */
    @GetMapping
    public ResponseEntity<List<UserSummary>> listUsers() {
        List<UserSummary> users = userRepository.findActiveSummaries().stream()
                .map(user -> new UserSummary(user.getId(), user.getUsername(), user.getFullName()))
                .toList();
        return ResponseEntity.ok(users);
    }

    /**
     * Get current authenticated user's profile.
     *
     * @param currentUser the authenticated user
     * @return ResponseEntity with user profile
     */
    @GetMapping("/me")
    public ResponseEntity<UserProfileResponse> getCurrentUser(@CurrentUser UserPrincipal currentUser) {
        log.info("Fetching profile for user: {}", currentUser.getUsername());

        UserProfileResponse response = new UserProfileResponse(
                currentUser.id(),
                currentUser.getUsername(),
                currentUser.email(),
                currentUser.getAuthorities().stream()
                        .map(GrantedAuthority::getAuthority)
                        .toList()
        );

        return ResponseEntity.ok(response);
    }

    /**
     * Response for the current user's own profile.
     */
    private record UserProfileResponse(Long id, String username, String email, List<String> roles) {}

    /**
     * Minimal user view for assignment dropdowns.
     */
    public record UserSummary(Long id, String username, String fullName) {}
}
