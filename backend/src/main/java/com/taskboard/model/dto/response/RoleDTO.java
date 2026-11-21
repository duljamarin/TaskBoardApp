package com.taskboard.model.dto.response;

import com.taskboard.model.entity.Role;

/**
 * DTO for a role, replacing the untyped {@code Map<String, Object>} the admin API used to return.
 */
public record RoleDTO(Long id, String name) {

    public static RoleDTO from(Role role) {
        return new RoleDTO(role.getId(), role.getName().name());
    }
}
