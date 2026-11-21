package com.taskboard.service.event;

import com.taskboard.model.entity.NotificationType;
import com.taskboard.service.NotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Writes notifications that are a consequence of a committed change.
 *
 * <p>Separate from {@link BoardEventListener} because these handlers write to the database. By the
 * time an AFTER_COMMIT listener runs the originating transaction is finished, so each handler
 * needs {@code REQUIRES_NEW} to get a transaction of its own — and that only takes effect when
 * Spring invokes the method through its proxy, which is why these do not live as private helpers
 * on the broadcasting listener.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationEventListener {

    private final NotificationService notificationService;

    /**
     * Tells a card's new assignee about it. Only a genuine change of assignee notifies, so editing
     * a title does not ping the assignee again.
     */
    @TransactionalEventListener
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onCardReassigned(CardUpdatedAppEvent event) {
        if (!event.assigneeChanged()
                || event.assignedToUserId() == null
                || event.assignedToUserId().equals(event.updatedByUserId())) {
            return;
        }

        try {
            notificationService.createNotification(
                    event.assignedToUserId(),
                    NotificationType.CARD_ASSIGNED,
                    "Card assigned to you",
                    "You were assigned to '%s' in board '%s'".formatted(
                            event.cardTitle(), event.boardName()),
                    event.cardId(), "CARD");
        } catch (Exception e) {
            log.error("Failed to notify user {} of assignment to card {}: {}",
                    event.assignedToUserId(), event.cardId(), e.getMessage());
        }
    }
}
