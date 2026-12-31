package com.taskboard.service;

import com.taskboard.exception.ConflictException;
import com.taskboard.exception.InvalidRequestException;
import com.taskboard.exception.ResourceNotFoundException;
import com.taskboard.model.dto.request.CardMoveDTO;
import com.taskboard.model.dto.response.CardDTO;
import com.taskboard.model.entity.*;
import com.taskboard.repository.CardRepository;
import com.taskboard.repository.CardRepository.CardSlotProjection;
import com.taskboard.repository.ListRepository;
import com.taskboard.repository.UserRepository;
import com.taskboard.service.event.CardMovedAppEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.stream.Stream;

/**
 * Service for card movement operations.
 * Handles the complex logic of moving cards between lists with proper position management.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CardMovementService {

    private final CardRepository cardRepository;
    private final ListRepository listRepository;
    private final UserRepository userRepository;
    private final ActivityLogService activityLogService;
    private final ApplicationEventPublisher eventPublisher;

    /**
     * How many times to re-read the card while trying to observe it under a lock on its own list.
     * Two passes suffice unless the card keeps moving between lists as this transaction locks them.
     */
    private static final int MAX_LOCK_ATTEMPTS = 5;

    // A move is always within one board (validateMove rejects anything else), so evicting the
    // result's board id covers both the source and the target list.
    @Caching(evict = {
            @CacheEvict(value = "boards", key = "#result.boardId()"),
            @CacheEvict(value = "boardSummaries", allEntries = true)
    })
    @Transactional
    public CardDTO moveCard(Long cardId, CardMoveDTO moveDTO, Long userId) {
        log.info("Moving card {} to list {} at position {} by user: {}",
                cardId, moveDTO.newListId(), moveDTO.newPosition(), userId);

        Card card = cardRepository.findByIdWithDetails(cardId)
                .orElseThrow(() -> new ResourceNotFoundException("Card", "id", cardId));

        BoardList newList = listRepository.findById(moveDTO.newListId())
                .orElseThrow(() -> new ResourceNotFoundException("List", "id", moveDTO.newListId()));

        User mover = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", userId));

        validateMove(card, newList);

        // The list and position read above are only a hint. A competing move of the same card
        // commits while this transaction waits for the list locks, so the shift ranges have to be
        // computed from the state as it stands once the locks are held — otherwise they are
        // applied over the wrong rows, which no version check catches because the shifts are bulk
        // updates.
        CardSlotProjection slot = lockListsAndReadSlot(cardId, newList.getId());

        Long oldListId = slot.getListId();
        String oldListName = slot.getListName();
        int oldPosition = slot.getPosition();

        if (!slot.getBoardId().equals(newList.getBoard().getId())) {
            throw new InvalidRequestException("Cannot move card to a list on a different board");
        }

        boolean sameList = oldListId.equals(newList.getId());
        int newPosition = clampPosition(moveDTO.newPosition(), newList.getId(), sameList);

        if (sameList) {
            moveWithinSameList(oldListId, oldPosition, newPosition);
        } else {
            moveToDifferentList(oldListId, oldPosition, newList.getId(), newPosition);
        }

        // The shift queries clear the persistence context, so re-read the card before mutating it.
        card = cardRepository.findByIdWithDetails(cardId)
                .orElseThrow(() -> new ResourceNotFoundException("Card", "id", cardId));
        card.setList(newList);
        card.setPosition(newPosition);
        card = cardRepository.save(card);

        log.info("Moved card '{}' from '{}' to '{}'", card.getTitle(), oldListName, newList.getName());

        logCardMoved(card, oldListName, mover);

        CardDTO cardDTO = CardDTO.from(card);
        eventPublisher.publishEvent(CardMovedAppEvent.builder()
                .cardId(card.getId())
                .cardTitle(card.getTitle())
                .boardId(card.getBoard().getId())
                .boardName(card.getBoard().getName())
                .fromListId(oldListId)
                .fromListName(oldListName)
                .fromPosition(oldPosition)
                .toListId(card.getList().getId())
                .toListName(card.getList().getName())
                .toPosition(card.getPosition())
                .movedByUserId(mover.getId())
                .movedByUsername(mover.getUsername())
                .cardDTO(cardDTO)
                .build());

        return cardDTO;
    }

    /**
     * Lock the affected list rows, always in ascending id order, to prevent deadlocks
     * between concurrent moves touching the same pair of lists.
     */
    private void lockLists(Long... listIds) {
        Stream.of(listIds).distinct().sorted().forEach(id ->
                listRepository.findByIdForUpdate(id)
                        .orElseThrow(() -> new ResourceNotFoundException("List", "id", id)));
    }

    /**
     * Lock the source and target lists, then read where the card actually sits.
     *
     * <p>Which list to lock depends on where the card is, so the source list has to be read before
     * the locks are taken and may be stale by the time they are granted. After locking, the slot is
     * re-read: if the card turns out to have moved to a list this transaction does not hold, that
     * list is locked too and the slot read again. Each pass either confirms the card's list under a
     * lock or observes a move that has already committed, so the loop converges — the bound only
     * stops a pathological stream of concurrent moves from spinning.
     *
     * <p>The bound is followed by one more read rather than an immediate conflict: the final pass
     * acquires a lock and would otherwise fail while holding the very thing that makes the slot
     * stable.
     */
    private CardSlotProjection lockListsAndReadSlot(Long cardId, Long targetListId) {
        Long lockedSourceListId = null;

        for (int attempt = 0; attempt < MAX_LOCK_ATTEMPTS; attempt++) {
            CardSlotProjection slot = cardRepository.findSlotById(cardId)
                    .orElseThrow(() -> new ResourceNotFoundException("Card", "id", cardId));

            // The card sits in a list this transaction already holds, so its slot cannot change.
            if (slot.getListId().equals(lockedSourceListId)) {
                return slot;
            }

            lockedSourceListId = slot.getListId();
            lockLists(lockedSourceListId, targetListId);
        }

        // The last pass took a lock and then had no pass left to use it. One more read either
        // confirms the slot under the lock this transaction now holds — in which case the move can
        // go ahead — or shows the card has moved again and the conflict is real.
        CardSlotProjection slot = cardRepository.findSlotById(cardId)
                .orElseThrow(() -> new ResourceNotFoundException("Card", "id", cardId));
        if (slot.getListId().equals(lockedSourceListId)) {
            return slot;
        }

        throw new ConflictException(
                "The card is being moved by too many people at once. Please try again.");
    }

    private void validateMove(Card card, BoardList targetList) {
        if (!card.getList().getBoard().getId().equals(targetList.getBoard().getId())) {
            throw new InvalidRequestException("Cannot move card to a list on a different board");
        }
    }

    /**
     * The requested position, clamped to the target list's valid range.
     *
     * <p>Within the same list the card already occupies a slot, so the last valid index is
     * {@code count - 1}; moving into another list adds one, so it is {@code count}. An
     * unclamped position past the end would leave a gap and break the shift arithmetic.
     */
    private int clampPosition(int requested, Long targetListId, boolean sameList) {
        int count = (int) cardRepository.countByListId(targetListId);
        int lastIndex = sameList ? Math.max(0, count - 1) : count;
        return Math.min(Math.max(requested, 0), lastIndex);
    }

    private void moveWithinSameList(Long listId, int oldPosition, int newPosition) {
        if (newPosition > oldPosition) {
            cardRepository.shiftDownBetween(listId, oldPosition, newPosition);
        } else if (newPosition < oldPosition) {
            cardRepository.shiftUpBetween(listId, oldPosition, newPosition);
        }
    }

    private void moveToDifferentList(Long oldListId, int oldPosition, Long newListId, int newPosition) {
        cardRepository.decrementPositionsAfter(oldListId, oldPosition);
        cardRepository.incrementPositionsFrom(newListId, newPosition);
    }

    private void logCardMoved(Card card, String fromListName, User mover) {
        activityLogService.record(ActivityRecord.builder()
                .board(card.getBoard())
                .userId(mover.getId())
                .type(ActivityType.CARD_MOVED)
                .description(String.format("Card '%s' was moved from '%s' to '%s' by %s",
                        card.getTitle(), fromListName, card.getList().getName(), mover.getUsername()))
                .detail("card_title", card.getTitle())
                .detail("from_list", fromListName)
                .detail("to_list", card.getList().getName())
                .detail("moved_by", mover.getUsername())
                .build());
    }
}
