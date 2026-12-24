package com.taskboard.model.dto.response;

import com.taskboard.security.UserPrincipal;
import org.springframework.security.core.GrantedAuthority;

import java.io.Serializable;
import java.util.List;

/**
 * The current user's own profile, built from the authenticated principal rather than a database
 * read — everything it exposes is already on the JWT.
 */
public record UserProfileResponse(
        Long id,
        String username,
        String email,
        List<String> roles
) implements Serializable {

    public UserProfileResponse {
        roles = roles == null ? List.of() : List.copyOf(roles);
    }

    public static UserProfileResponse from(UserPrincipal principal) {
        return new UserProfileResponse(
                principal.id(),
                principal.getUsername(),
                principal.email(),
                principal.getAuthorities().stream()
                        .map(GrantedAuthority::getAuthority)
                        .toList());
    }
}
