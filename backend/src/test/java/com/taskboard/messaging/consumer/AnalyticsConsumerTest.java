package com.taskboard.messaging.consumer;

import com.taskboard.model.entity.Priority;
import com.taskboard.model.event.BoardCreatedEvent;
import com.taskboard.model.event.CardCreatedEvent;
import com.taskboard.model.event.CardMovedEvent;
import com.taskboard.model.event.CommentAddedEvent;
import com.taskboard.model.event.DomainEvent;
import com.taskboard.service.AnalyticsMetricStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.support.converter.MessageConverter;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * Dispatch and idempotency for the analytics queue consumer.
 *
 * <p>{@code DomainEvent} is sealed and the consumer switches exhaustively over its four permitted
 * subtypes, so each case below stands for one arm of that switch; a fifth event type would not
 * compile until it is added there, which is the point of the sealing.
 *
 * <p>The counters are Redis {@code INCR}s and therefore not idempotent, so the guard being consulted
 * <em>before</em> any metric is touched is asserted explicitly rather than assumed.
 */
@ExtendWith(MockitoExtension.class)
class AnalyticsConsumerTest {

    private static final String CONSUMER = "analytics";
    private static final String MESSAGE_ID = "outbox-7";

    @Mock
    private MessageConverter messageConverter;

    @Mock
    private AnalyticsMetricStore metricStore;

    @Mock
    private ConsumedEventGuard consumedEventGuard;

    @InjectMocks
    private AnalyticsConsumer analyticsConsumer;

    private static Message messageWithId(String messageId) {
        MessageProperties properties = new MessageProperties();
        properties.setMessageId(messageId);
        return new Message(new byte[0], properties);
    }

    private Message deliver(Object payload) {
        Message message = messageWithId(MESSAGE_ID);
        when(messageConverter.fromMessage(message)).thenReturn(payload);
        return message;
    }

    private Message deliverClaimed(DomainEvent event) {
        Message message = deliver(event);
        when(consumedEventGuard.claim(CONSUMER, MESSAGE_ID)).thenReturn(true);
        return message;
    }

    private static CardMovedEvent cardMoved(Long movedByUserId) {
        return CardMovedEvent.builder()
                .cardId(10L)
                .cardTitle("Write tests")
                .boardId(3L)
                .boardName("Test Board")
                .fromListId(1L)
                .fromListName("To Do")
                .fromPosition(0)
                .toListId(2L)
                .toListName("Doing")
                .toPosition(1)
                .movedByUserId(movedByUserId)
                .movedByUsername("testuser")
                .timestamp(LocalDateTime.now())
                .build();
    }

    private static CardCreatedEvent cardCreated(Priority priority, Long createdByUserId) {
        return CardCreatedEvent.builder()
                .cardId(10L)
                .cardTitle("Write tests")
                .boardId(3L)
                .boardName("Test Board")
                .listId(1L)
                .listName("To Do")
                .priority(priority)
                .assignedToUserId(5L)
                .createdByUserId(createdByUserId)
                .createdByUsername("testuser")
                .timestamp(LocalDateTime.now())
                .build();
    }

    private static BoardCreatedEvent boardCreated(Long createdByUserId) {
        return BoardCreatedEvent.builder()
                .boardId(3L)
                .boardName("Test Board")
                .description("Test Description")
                .color("#3498db")
                .createdByUserId(createdByUserId)
                .createdByUsername("testuser")
                .timestamp(LocalDateTime.now())
                .build();
    }

    private static CommentAddedEvent commentAdded() {
        return CommentAddedEvent.builder()
                .commentId(99L)
                .cardId(10L)
                .cardTitle("Write tests")
                .boardId(3L)
                .boardName("Test Board")
                .authorId(5L)
                .authorUsername("commenter")
                .contentPreview("looks good")
                .timestamp(LocalDateTime.now())
                .build();
    }

    // ── dispatch ────────────────────────────────────────────────────────

    /**
     * The board and user counters are entity-scoped (they expire when the entity goes quiet) while
     * the running total is not, so the two store methods are not interchangeable.
     */
    @Test
    void handleEvent_CardMovedEvent_ShouldIncrementTotalAndEntityMoveCounters() {
        Message message = deliverClaimed(cardMoved(7L));

        analyticsConsumer.handleEvent(message);

        verify(metricStore).increment("cards_moved_total");
        verify(metricStore).incrementEntityMetric("cards_moved_board_3");
        verify(metricStore).incrementEntityMetric("cards_moved_by_user_7");
    }

    @Test
    void handleEvent_CardMovedEventWithoutActingUser_ShouldSkipPerUserCounter() {
        Message message = deliverClaimed(cardMoved(null));

        analyticsConsumer.handleEvent(message);

        verify(metricStore).increment("cards_moved_total");
        verify(metricStore).incrementEntityMetric("cards_moved_board_3");
        verifyNoMoreInteractions(metricStore);
    }

    /**
     * The priority breakdown is a plain counter, not an entity one: the set of priorities is fixed
     * and {@code AnalyticsService} reads these back for its distribution, so they must not expire.
     */
    @Test
    void handleEvent_CardCreatedEvent_ShouldIncrementCreationCountersIncludingPriority() {
        Message message = deliverClaimed(cardCreated(Priority.HIGH, 7L));

        analyticsConsumer.handleEvent(message);

        verify(metricStore).increment("cards_created_total");
        verify(metricStore).increment("cards_created_priority_high");
        verify(metricStore).incrementEntityMetric("cards_created_board_3");
        verify(metricStore).incrementEntityMetric("cards_created_by_user_7");
    }

    @Test
    void handleEvent_CardCreatedEventWithCriticalPriority_ShouldLowercaseTheMetricName() {
        Message message = deliverClaimed(cardCreated(Priority.CRITICAL, 7L));

        analyticsConsumer.handleEvent(message);

        verify(metricStore).increment("cards_created_priority_critical");
    }

    @Test
    void handleEvent_CardCreatedEventWithoutActingUser_ShouldSkipPerUserCounter() {
        Message message = deliverClaimed(cardCreated(Priority.LOW, null));

        analyticsConsumer.handleEvent(message);

        verify(metricStore).increment("cards_created_total");
        verify(metricStore).increment("cards_created_priority_low");
        verify(metricStore).incrementEntityMetric("cards_created_board_3");
        verifyNoMoreInteractions(metricStore);
    }

    @Test
    void handleEvent_BoardCreatedEvent_ShouldIncrementBoardCounters() {
        Message message = deliverClaimed(boardCreated(7L));

        analyticsConsumer.handleEvent(message);

        verify(metricStore).increment("boards_created_total");
        verify(metricStore).incrementEntityMetric("boards_created_by_user_7");
    }

    @Test
    void handleEvent_BoardCreatedEventWithoutActingUser_ShouldSkipPerUserCounter() {
        Message message = deliverClaimed(boardCreated(null));

        analyticsConsumer.handleEvent(message);

        verify(metricStore).increment("boards_created_total");
        verifyNoMoreInteractions(metricStore);
    }

    /**
     * Comments are not bound to the analytics queue. The arm exists only so the sealed switch stays
     * exhaustive, and must move no counter if the binding ever changes.
     */
    @Test
    void handleEvent_CommentAddedEvent_ShouldMoveNoCounter() {
        Message message = deliverClaimed(commentAdded());

        analyticsConsumer.handleEvent(message);

        verifyNoInteractions(metricStore);
    }

    // ── idempotency ─────────────────────────────────────────────────────

    @Test
    void handleEvent_DuplicateDelivery_ShouldMoveNoCounter() {
        Message message = deliver(cardMoved(7L));
        when(consumedEventGuard.claim(CONSUMER, MESSAGE_ID)).thenReturn(false);

        analyticsConsumer.handleEvent(message);

        verifyNoInteractions(metricStore);
    }

    /**
     * Ordering, not just presence: a counter incremented before the claim is settled is a counter
     * that a redelivery double-counts.
     */
    @Test
    void handleEvent_ShouldConsultGuardBeforeTouchingAnyCounter() {
        Message message = deliverClaimed(cardMoved(7L));

        analyticsConsumer.handleEvent(message);

        InOrder inOrder = inOrder(consumedEventGuard, metricStore);
        inOrder.verify(consumedEventGuard).claim(CONSUMER, MESSAGE_ID);
        inOrder.verify(metricStore).increment("cards_moved_total");
    }

    /**
     * The guard is keyed by a stable consumer name; changing it replays every event once, so the
     * literal is pinned here.
     */
    @Test
    void handleEvent_ShouldClaimUnderTheAnalyticsConsumerName() {
        Message message = deliverClaimed(boardCreated(7L));

        analyticsConsumer.handleEvent(message);

        verify(consumedEventGuard).claim("analytics", MESSAGE_ID);
    }

    @Test
    void handleEvent_MessageWithoutId_ShouldStillReachTheGuard() {
        Message message = messageWithId(null);
        when(messageConverter.fromMessage(message)).thenReturn(boardCreated(7L));
        when(consumedEventGuard.claim(CONSUMER, null)).thenReturn(true);

        analyticsConsumer.handleEvent(message);

        verify(metricStore).increment("boards_created_total");
    }

    // ── payloads that are not domain events ─────────────────────────────

    @Test
    void handleEvent_NonDomainEventPayload_ShouldBeDroppedWithoutClaimingIt() {
        Message message = deliver("not an event");

        analyticsConsumer.handleEvent(message);

        verifyNoInteractions(consumedEventGuard, metricStore);
    }

    @Test
    void handleEvent_NullPayload_ShouldBeDroppedWithoutClaimingIt() {
        Message message = deliver(null);

        analyticsConsumer.handleEvent(message);

        verifyNoInteractions(consumedEventGuard, metricStore);
    }

    // ── current behaviour worth knowing about ───────────────────────────

    /**
     * An event carrying no priority must still be counted in full.
     *
     * <p>{@code handleCardCreated} dereferences {@code priority()} to build the metric name, and it
     * runs after {@code ConsumedEventGuard} has claimed the event in its own transaction — so a null
     * here used to throw <em>after</em> the event was recorded as handled, losing the priority and
     * per-user counters permanently while the aggregate totals stayed applied. {@code
     * CardCreatedEvent}'s canonical constructor now defaults it to {@code MEDIUM}, matching
     * {@code CreateCardRequest}, and both the builder and Jackson route through it.
     */
    @Test
    void handleEvent_CardCreatedEventWithNullPriority_ShouldDefaultToMediumAndCountEverything() {
        Message message = deliverClaimed(cardCreated(null, 7L));

        analyticsConsumer.handleEvent(message);

        verify(consumedEventGuard).claim(CONSUMER, MESSAGE_ID);
        verify(metricStore).increment("cards_created_total");
        verify(metricStore).incrementEntityMetric("cards_created_board_3");
        verify(metricStore).increment("cards_created_priority_medium");
        verify(metricStore).incrementEntityMetric("cards_created_by_user_7");
        verifyNoMoreInteractions(metricStore);
    }

    /** The default is applied at construction, so the event itself never carries a null priority. */
    @Test
    void cardCreatedEvent_BuiltWithoutAPriority_ShouldDefaultToMedium() {
        assertThat(cardCreated(null, 7L).priority()).isEqualTo(Priority.MEDIUM);
    }
}
