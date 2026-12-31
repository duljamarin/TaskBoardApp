package com.taskboard.messaging.consumer;

import com.taskboard.model.entity.Card;
import com.taskboard.model.entity.NotificationType;
import com.taskboard.model.entity.User;
import com.taskboard.model.event.BoardCreatedEvent;
import com.taskboard.model.event.CardCreatedEvent;
import com.taskboard.model.event.CardMovedEvent;
import com.taskboard.model.event.CommentAddedEvent;
import com.taskboard.model.event.DomainEvent;
import com.taskboard.model.entity.Priority;
import com.taskboard.repository.CardRepository;
import com.taskboard.service.NotificationService;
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
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Dispatch and idempotency for the notifications queue consumer.
 *
 * <p>Notifications are rows, not counters, so a redelivery that slips past the guard hands the
 * recipient the same notification twice. Each arm of the exhaustive switch over the sealed
 * {@code DomainEvent} hierarchy is covered, together with the "do not notify the person who caused
 * the event" rule that both card-moved and comment-added share.
 */
@ExtendWith(MockitoExtension.class)
class NotificationConsumerTest {

    private static final String CONSUMER = "notifications";
    private static final String MESSAGE_ID = "outbox-11";
    private static final Long CARD_ID = 10L;
    private static final Long ASSIGNEE_ID = 5L;
    private static final Long ACTOR_ID = 7L;

    @Mock
    private NotificationService notificationService;

    @Mock
    private CardRepository cardRepository;

    @Mock
    private MessageConverter messageConverter;

    @Mock
    private ConsumedEventGuard consumedEventGuard;

    @InjectMocks
    private NotificationConsumer notificationConsumer;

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

    private static Card cardAssignedTo(Long assigneeId) {
        User assignee = assigneeId == null ? null : User.builder()
                .id(assigneeId)
                .username("assignee")
                .email("assignee@example.com")
                .fullName("The Assignee")
                .active(true)
                .build();

        return Card.builder()
                .id(CARD_ID)
                .title("Write tests")
                .assignedTo(assignee)
                .build();
    }

    private static CardMovedEvent cardMoved(Long movedByUserId) {
        return CardMovedEvent.builder()
                .cardId(CARD_ID)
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
                .movedByUsername("mover")
                .timestamp(LocalDateTime.now())
                .build();
    }

    private static CardCreatedEvent cardCreated(Long assignedToUserId, Long createdByUserId) {
        return CardCreatedEvent.builder()
                .cardId(CARD_ID)
                .cardTitle("Write tests")
                .boardId(3L)
                .boardName("Test Board")
                .listId(1L)
                .listName("To Do")
                .priority(Priority.MEDIUM)
                .assignedToUserId(assignedToUserId)
                .createdByUserId(createdByUserId)
                .createdByUsername("creator")
                .timestamp(LocalDateTime.now())
                .build();
    }

    private static CommentAddedEvent commentAdded(Long authorId) {
        return CommentAddedEvent.builder()
                .commentId(99L)
                .cardId(CARD_ID)
                .cardTitle("Write tests")
                .boardId(3L)
                .boardName("Test Board")
                .authorId(authorId)
                .authorUsername("commenter")
                .contentPreview("looks good")
                .timestamp(LocalDateTime.now())
                .build();
    }

    private static BoardCreatedEvent boardCreated() {
        return BoardCreatedEvent.builder()
                .boardId(3L)
                .boardName("Test Board")
                .description("Test Description")
                .color("#3498db")
                .createdByUserId(ACTOR_ID)
                .createdByUsername("creator")
                .timestamp(LocalDateTime.now())
                .build();
    }

    // ── CardMovedEvent ──────────────────────────────────────────────────

    @Test
    void handleEvent_CardMovedEvent_ShouldNotifyTheAssignee() {
        Message message = deliverClaimed(cardMoved(ACTOR_ID));
        when(cardRepository.findByIdWithDetails(CARD_ID))
                .thenReturn(Optional.of(cardAssignedTo(ASSIGNEE_ID)));

        notificationConsumer.handleEvent(message);

        verify(notificationService).createNotification(
                ASSIGNEE_ID,
                NotificationType.CARD_MOVED,
                "Card moved",
                "'Write tests' was moved from 'To Do' to 'Doing'",
                CARD_ID,
                "CARD");
    }

    /**
     * The user who moved the card does not need to be told they moved it.
     */
    @Test
    void handleEvent_CardMovedByItsOwnAssignee_ShouldNotNotify() {
        Message message = deliverClaimed(cardMoved(ASSIGNEE_ID));
        when(cardRepository.findByIdWithDetails(CARD_ID))
                .thenReturn(Optional.of(cardAssignedTo(ASSIGNEE_ID)));

        notificationConsumer.handleEvent(message);

        verifyNoInteractions(notificationService);
    }

    @Test
    void handleEvent_CardMovedWithNoAssignee_ShouldNotNotify() {
        Message message = deliverClaimed(cardMoved(ACTOR_ID));
        when(cardRepository.findByIdWithDetails(CARD_ID))
                .thenReturn(Optional.of(cardAssignedTo(null)));

        notificationConsumer.handleEvent(message);

        verifyNoInteractions(notificationService);
    }

    /**
     * The card may have been deleted between publication and delivery; that is not an error.
     */
    @Test
    void handleEvent_CardMovedForMissingCard_ShouldNotNotify() {
        Message message = deliverClaimed(cardMoved(ACTOR_ID));
        when(cardRepository.findByIdWithDetails(CARD_ID)).thenReturn(Optional.empty());

        notificationConsumer.handleEvent(message);

        verifyNoInteractions(notificationService);
    }

    // ── CardCreatedEvent ────────────────────────────────────────────────

    /**
     * Creation reads the assignee straight off the event rather than reloading the card, so no
     * repository lookup should happen on this arm at all.
     */
    @Test
    void handleEvent_CardCreatedWithAssignee_ShouldNotifyAssigneeWithoutReloadingTheCard() {
        Message message = deliverClaimed(cardCreated(ASSIGNEE_ID, ACTOR_ID));

        notificationConsumer.handleEvent(message);

        verify(notificationService).createNotification(
                ASSIGNEE_ID,
                NotificationType.CARD_ASSIGNED,
                "Card assigned to you",
                "You were assigned to 'Write tests' in board 'Test Board'",
                CARD_ID,
                "CARD");
        verifyNoInteractions(cardRepository);
    }

    @Test
    void handleEvent_CardCreatedAndSelfAssigned_ShouldNotNotify() {
        Message message = deliverClaimed(cardCreated(ACTOR_ID, ACTOR_ID));

        notificationConsumer.handleEvent(message);

        verifyNoInteractions(notificationService);
    }

    @Test
    void handleEvent_CardCreatedUnassigned_ShouldNotNotify() {
        Message message = deliverClaimed(cardCreated(null, ACTOR_ID));

        notificationConsumer.handleEvent(message);

        verifyNoInteractions(notificationService);
    }

    // ── CommentAddedEvent ───────────────────────────────────────────────

    /**
     * A comment notification points at the comment, not at the card, so the reference pair must be
     * the comment id and {@code "COMMENT"}.
     */
    @Test
    void handleEvent_CommentAddedEvent_ShouldNotifyAssigneeWithCommentReference() {
        Message message = deliverClaimed(commentAdded(ACTOR_ID));
        when(cardRepository.findByIdWithDetails(CARD_ID))
                .thenReturn(Optional.of(cardAssignedTo(ASSIGNEE_ID)));

        notificationConsumer.handleEvent(message);

        verify(notificationService).createNotification(
                ASSIGNEE_ID,
                NotificationType.COMMENT_ADDED,
                "New comment",
                "'commenter' commented on 'Write tests'",
                99L,
                "COMMENT");
    }

    @Test
    void handleEvent_CommentAddedByTheAssignee_ShouldNotNotify() {
        Message message = deliverClaimed(commentAdded(ASSIGNEE_ID));
        when(cardRepository.findByIdWithDetails(CARD_ID))
                .thenReturn(Optional.of(cardAssignedTo(ASSIGNEE_ID)));

        notificationConsumer.handleEvent(message);

        verifyNoInteractions(notificationService);
    }

    // ── BoardCreatedEvent ───────────────────────────────────────────────

    /**
     * Board creation has no recipient. The arm exists to keep the sealed switch exhaustive and must
     * neither write a notification nor touch the database.
     */
    @Test
    void handleEvent_BoardCreatedEvent_ShouldOnlyLog() {
        Message message = deliverClaimed(boardCreated());

        notificationConsumer.handleEvent(message);

        verifyNoInteractions(notificationService, cardRepository);
    }

    // ── idempotency ─────────────────────────────────────────────────────

    @Test
    void handleEvent_DuplicateDelivery_ShouldWriteNoNotification() {
        Message message = deliver(cardCreated(ASSIGNEE_ID, ACTOR_ID));
        when(consumedEventGuard.claim(CONSUMER, MESSAGE_ID)).thenReturn(false);

        notificationConsumer.handleEvent(message);

        verifyNoInteractions(notificationService, cardRepository);
    }

    @Test
    void handleEvent_ShouldConsultGuardBeforeWritingAnyNotification() {
        Message message = deliverClaimed(cardCreated(ASSIGNEE_ID, ACTOR_ID));

        notificationConsumer.handleEvent(message);

        InOrder inOrder = inOrder(consumedEventGuard, notificationService);
        inOrder.verify(consumedEventGuard).claim(CONSUMER, MESSAGE_ID);
        inOrder.verify(notificationService).createNotification(
                anyLong(), any(NotificationType.class), anyString(), anyString(), anyLong(), anyString());
    }

    @Test
    void handleEvent_ShouldClaimUnderTheNotificationsConsumerName() {
        Message message = deliverClaimed(boardCreated());

        notificationConsumer.handleEvent(message);

        verify(consumedEventGuard).claim(eq("notifications"), eq(MESSAGE_ID));
    }

    @Test
    void handleEvent_MessageWithoutId_ShouldStillReachTheGuard() {
        Message message = messageWithId(null);
        when(messageConverter.fromMessage(message)).thenReturn(cardCreated(ASSIGNEE_ID, ACTOR_ID));
        when(consumedEventGuard.claim(CONSUMER, null)).thenReturn(true);

        notificationConsumer.handleEvent(message);

        verify(notificationService).createNotification(
                eq(ASSIGNEE_ID), eq(NotificationType.CARD_ASSIGNED),
                anyString(), anyString(), eq(CARD_ID), eq("CARD"));
    }

    // ── payloads that are not domain events ─────────────────────────────

    @Test
    void handleEvent_NonDomainEventPayload_ShouldBeDroppedWithoutClaimingIt() {
        Message message = deliver(42);

        notificationConsumer.handleEvent(message);

        verifyNoInteractions(consumedEventGuard, notificationService, cardRepository);
    }

    @Test
    void handleEvent_NullPayload_ShouldBeDroppedWithoutClaimingIt() {
        Message message = deliver(null);

        notificationConsumer.handleEvent(message);

        verifyNoInteractions(consumedEventGuard, notificationService, cardRepository);
    }
}
