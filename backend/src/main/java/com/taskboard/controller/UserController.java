package com.taskboard.controller;

import com.taskboard.model.dto.response.UserProfileResponse;
import com.taskboard.model.dto.response.UserSummaryDTO;
import com.taskboard.security.CurrentUser;
import com.taskboard.security.UserPrincipal;
import com.taskboard.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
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

    private final UserService userService;

    /**
     * List active users (id, username, fullName) for assignment dropdowns.
     *
     * <p>Readable by any authenticated caller, which makes it a directory of every active account.
     * That is deliberate — the assignment picker needs it — but worth revisiting if membership-
     * scoped assignment is ever introduced.
     */
    @GetMapping
    public ResponseEntity<List<UserSummaryDTO>> listUsers() {
        return ResponseEntity.ok(userService.listActiveUsers());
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
        return ResponseEntity.ok(UserProfileResponse.from(currentUser));
    }
}
