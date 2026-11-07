package com.taskboard.model.entity;

import java.util.Comparator;

/**
 * Roles a user can hold within a board, most privileged first.
 *
 * <p>The hierarchy is expressed as an explicit rank rather than as declaration order, so
 * reordering or inserting a constant cannot silently change who is allowed to do what.
 */
public enum BoardMemberRole {

    /** Full control: delete the board, manage members. */
    OWNER(3),

    /** Modify board content: lists, cards. */
    EDITOR(2),

    /** Read access plus card assignment. */
    MEMBER(1);

    /**
     * Orders roles by privilege, most privileged first — derived from {@code rank}, so it follows
     * the hierarchy rather than the declaration order.
     */
    public static final Comparator<BoardMemberRole> MOST_PRIVILEGED_FIRST =
            Comparator.comparingInt((BoardMemberRole role) -> role.rank).reversed();

    private final int rank;

    BoardMemberRole(int rank) {
        this.rank = rank;
    }

    /**
     * Whether this role grants at least everything {@code required} grants.
     */
    public boolean atLeast(BoardMemberRole required) {
        return this.rank >= required.rank;
    }
}
