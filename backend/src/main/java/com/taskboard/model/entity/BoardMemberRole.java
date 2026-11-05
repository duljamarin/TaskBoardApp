package com.taskboard.model.entity;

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
