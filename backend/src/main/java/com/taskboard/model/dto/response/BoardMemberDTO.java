package com.taskboard.model.dto.response;

import com.taskboard.model.entity.BoardMember;
import lombok.Builder;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * Data Transfer Object for BoardMember entity.
 */
@Builder
public record BoardMemberDTO(
        Long id,
        Long userId,
        String username,
        String fullName,
        String role,
        LocalDateTime createdAt
) implements Serializable {

    /**
     * Convert a BoardMember entity to a BoardMemberDTO. Reads the lazy {@code user} association.
     */
    public static BoardMemberDTO from(BoardMember member) {
        return BoardMemberDTO.builder()
                .id(member.getId())
                .userId(member.getUser().getId())
                .username(member.getUser().getUsername())
                .fullName(member.getUser().getFullName())
                .role(member.getRole().name())
                .createdAt(member.getCreatedAt())
                .build();
    }
}
