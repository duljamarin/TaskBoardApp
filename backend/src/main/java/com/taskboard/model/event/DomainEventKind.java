package com.taskboard.model.event;

import java.util.Arrays;
import java.util.Optional;

/**
 * The stable name of each {@link DomainEvent} type.
 *
 * <p>Outbox rows and message headers carry this name instead of a fully-qualified class name, so
 * renaming or moving an event class does not strand messages that are already in flight.
 *
 * <p>Adding a permitted subtype to {@code DomainEvent} without adding it here is a compile error
 * in {@link #of(Class)}'s exhaustive switch.
 */
public enum DomainEventKind {

    CARD_MOVED(CardMovedEvent.class),
    CARD_CREATED(CardCreatedEvent.class),
    BOARD_CREATED(BoardCreatedEvent.class),
    COMMENT_ADDED(CommentAddedEvent.class);

    private final Class<? extends DomainEvent> eventClass;

    DomainEventKind(Class<? extends DomainEvent> eventClass) {
        this.eventClass = eventClass;
    }

    public Class<? extends DomainEvent> eventClass() {
        return eventClass;
    }

    /**
     * The kind of a given event.
     */
    public static DomainEventKind of(DomainEvent event) {
        return switch (event) {
            case CardMovedEvent ignored -> CARD_MOVED;
            case CardCreatedEvent ignored -> CARD_CREATED;
            case BoardCreatedEvent ignored -> BOARD_CREATED;
            case CommentAddedEvent ignored -> COMMENT_ADDED;
        };
    }

    /**
     * Look a kind up by its stored name, tolerating a name this build does not know — an outbox
     * row written by a newer version, for instance.
     */
    public static Optional<DomainEventKind> byName(String name) {
        return Arrays.stream(values())
                .filter(kind -> kind.name().equals(name))
                .findFirst();
    }
}
