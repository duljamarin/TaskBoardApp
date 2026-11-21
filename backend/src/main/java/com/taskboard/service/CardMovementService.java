package com.taskboard.service;

import com.taskboard.exception.InvalidRequestException;
import com.taskboard.exception.ResourceNotFoundException;
import com.taskboard.model.dto.request.CardMoveDTO;
import com.taskboard.model.dto.response.CardDTO;
import com.taskboard.model.entity.*;
import com.taskboard.repository.CardRepository;
import com.taskboard.repository.ListRepository;
import com.taskboard.repository.UserRepository;
import com.taskboard.service.event.CardMovedAppEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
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

    @CacheEvict(value = "boards", allEntries = true)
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

        Long oldListId = card.getList().getId();
        String oldListName = card.getList().getName();
        int oldPosition = card.getPosition();

        lockLists(oldListId, newList.getId());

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
                .user(mover)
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
