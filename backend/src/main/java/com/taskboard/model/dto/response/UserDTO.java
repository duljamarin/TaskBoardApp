package com.taskboard.model.dto.response;

import com.taskboard.model.entity.User;
import lombok.Builder;

import java.time.LocalDateTime;
import java.util.List;

/**
 * DTO for user information (admin view).
 */
@Builder
public record UserDTO(
        Long id,
        String username,
        String email,
        String fullName,
        Boolean active,
        List<String> roles,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {

    public UserDTO {
        roles = roles == null ? List.of() : List.copyOf(roles);
    }

    /**
     * Convert a User entity to a UserDTO. Reads the {@code roles} association.
     */
    public static UserDTO from(User user) {
        return UserDTO.builder()
                .id(user.getId())
                .username(user.getUsername())
                .email(user.getEmail())
                .fullName(user.getFullName())
                .active(user.getActive())
                .roles(user.getRoles().stream()
                        .map(role -> role.getName().name())
                        .toList())
                .createdAt(user.getCreatedAt())
                .updatedAt(user.getUpdatedAt())
                .build();
    }
}
