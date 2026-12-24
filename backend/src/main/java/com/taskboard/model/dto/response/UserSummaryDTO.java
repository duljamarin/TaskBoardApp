package com.taskboard.model.dto.response;

import com.taskboard.repository.UserRepository.UserSummaryProjection;

import java.io.Serializable;

/**
 * Minimal user view for assignment pickers — just enough to label a dropdown entry.
 *
 * <p>Deliberately narrower than {@link UserDTO}: this is the one user view handed to every
 * authenticated caller, so it carries no email, roles or status.
 */
public record UserSummaryDTO(
        Long id,
        String username,
        String fullName
) implements Serializable {

    public static UserSummaryDTO from(UserSummaryProjection projection) {
        return new UserSummaryDTO(
                projection.getId(),
                projection.getUsername(),
                projection.getFullName());
    }
}
