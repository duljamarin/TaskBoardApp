package com.taskboard.model.dto.request;

import jakarta.validation.constraints.NotBlank;

/**
 * DTO for assigning/removing a role to/from a user.
 */
public record RoleAssignmentRequest(

        @NotBlank(message = "Role name is required")
        String roleName
) {
}
