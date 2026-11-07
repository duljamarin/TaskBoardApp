package com.taskboard.model.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.Comparator;

/**
 * Join entity representing a user's membership in a board.
 */
@Entity
@Table(name = "board_members",
       uniqueConstraints = @UniqueConstraint(columnNames = {"board_id", "user_id"}))
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BoardMember implements Serializable {

    /**
     * Presentation order for a board's member list: owner first, then alphabetically by username
     * within a role. Requires the {@code user} association to be initialised.
     */
    public static final Comparator<BoardMember> MOST_PRIVILEGED_FIRST =
            Comparator.comparing(BoardMember::getRole, BoardMemberRole.MOST_PRIVILEGED_FIRST)
                    .thenComparing(member -> member.getUser().getUsername(),
                            String.CASE_INSENSITIVE_ORDER);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "board_id", nullable = false)
    private Board board;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Builder.Default
    private BoardMemberRole role = BoardMemberRole.MEMBER;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;
}
