package com.taskboard.service;

import com.taskboard.exception.ResourceNotFoundException;
import com.taskboard.model.dto.request.CreateCardRequest;
import com.taskboard.model.dto.request.UpdateCardRequest;
import com.taskboard.model.dto.response.CardDTO;
import com.taskboard.model.entity.*;
import com.taskboard.repository.BoardMemberRepository;
import com.taskboard.repository.CardRepository;
import com.taskboard.repository.ListRepository;
import com.taskboard.repository.UserRepository;
import com.taskboard.service.event.CardCreatedAppEvent;
import com.taskboard.service.event.CardDeletedAppEvent;
import com.taskboard.service.event.CardUpdatedAppEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/**
 * Service for card operations.
 * Publishes Spring application events for post-commit side effects (WebSocket, RabbitMQ).
 * Card movement logic is in CardMovementService.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CardService {

    private final CardRepository cardRepository;
    private final ListRepository listRepository;
    private final UserRepository userRepository;
    private final BoardMemberRepository boardMemberRepository;
    private final ActivityLogService activityLogService;
    private final ApplicationEventPublisher eventPublisher;

    @Transactional(readOnly = true)
    public List<CardDTO> getCardsByListId(Long listId) {
        log.debug("Fetching cards for list: {}", listId);
        return cardRepository.findByListIdWithDetails(listId).stream()
                .map(CardDTO::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public CardDTO getCardById(Long id) {
        log.debug("Fetching card with id: {}", id);
        Card card = cardRepository.findByIdWithDetails(id)
                .orElseThrow(() -> new ResourceNotFoundException("Card", "id", id));
        return CardDTO.from(card);
    }

    @Caching(evict = {
            @CacheEvict(value = "boards", key = "#result.boardId()"),
            @CacheEvict(value = "boardSummaries", allEntries = true)
    })
    @Transactional
    public CardDTO createCard(CreateCardRequest request, Long userId) {
        log.info("Creating new card: {} in list: {} by user: {}", request.title(), request.listId(), userId);

        // Lock the list row to serialize concurrent position calculations
        listRepository.findByIdForUpdate(request.listId())
                .orElseThrow(() -> new ResourceNotFoundException("List", "id", request.listId()));

        int cardCount = (int) cardRepository.countByListId(request.listId());
        int position;
        if (request.position() == null) {
            position = cardCount;
        } else {
            // Clamp rather than trust: a position past the end would leave a gap, and the shift
            // queries assume a contiguous 0..n-1 range.
            position = Math.min(request.position(), cardCount);
            cardRepository.incrementPositionsFrom(request.listId(), position);
        }

        // Read after the shift, not before it. `incrementPositionsFrom` is
        // `@Modifying(clearAutomatically = true)`, so it detaches everything read earlier in this
        // transaction and unsets the session on `BoardList.board`'s uninitialized LAZY proxy —
        // `card.getBoard()` below could then not navigate it. In the no-shift path nothing was
        // cleared and this resolves from the persistence context without a second select.
        BoardList list = listRepository.findById(request.listId())
                .orElseThrow(() -> new ResourceNotFoundException("List", "id", request.listId()));

        User assignedTo = resolveAssignee(request.assignedToId());

        User creator = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", userId));

        Card card = Card.builder()
                .title(request.title())
                .description(request.description())
                .list(list)
                .position(position)
                .assignedTo(assignedTo)
                .priority(request.priority())
                .dueDate(atStartOfDay(request.dueDate()))
                .build();

        card = cardRepository.save(card);
        log.info("Created card with id: {} by user: {}", card.getId(), creator.getUsername());

        if (card.getAssignedTo() != null) {
            ensureBoardMembership(card.getBoard(), card.getAssignedTo());
        }

        logCardCreated(card, creator);

        CardDTO cardDTO = CardDTO.from(card);
        eventPublisher.publishEvent(CardCreatedAppEvent.builder()
                .cardId(card.getId())
                .cardTitle(card.getTitle())
                .boardId(card.getBoard().getId())
                .boardName(card.getBoard().getName())
                .listId(card.getList().getId())
                .listName(card.getList().getName())
                .priority(card.getPriority())
                .dueDate(card.getDueDate())
                .assignedToUserId(card.getAssignedTo() != null ? card.getAssignedTo().getId() : null)
                .createdByUserId(userId)
                .createdByUsername(creator.getUsername())
                .cardDTO(cardDTO)
                .build());

        return cardDTO;
    }

    /**
     * Replace a card's editable fields.
     *
     * <p>Every field is applied as supplied — a null assignee unassigns the card — so the result
     * depends only on the request, not on what the card happened to hold before.
     */
    @Caching(evict = {
            @CacheEvict(value = "boards", key = "#result.boardId()"),
            @CacheEvict(value = "boardSummaries", allEntries = true)
    })
    @Transactional
    public CardDTO updateCard(Long id, UpdateCardRequest request, Long actingUserId) {
        log.info("Updating card with id: {}", id);

        Card card = cardRepository.findByIdWithDetails(id)
                .orElseThrow(() -> new ResourceNotFoundException("Card", "id", id));

        Long previousAssigneeId = card.getAssignedTo() != null ? card.getAssignedTo().getId() : null;

        card.setTitle(request.title());
        card.setDescription(request.description());
        card.setPriority(request.priority());
        card.setDueDate(atStartOfDay(request.dueDate()));
        card.setAssignedTo(resolveAssignee(request.assignedToId()));

        card = cardRepository.save(card);
        log.info("Updated card: {}", card.getTitle());

        if (card.getAssignedTo() != null) {
            ensureBoardMembership(card.getBoard(), card.getAssignedTo());
        }

        activityLogService.record(ActivityRecord.builder()
                .board(card.getBoard())
                .userId(actingUserId)
                .type(ActivityType.CARD_UPDATED)
                .description(String.format("Card '%s' was updated", card.getTitle()))
                .detail("card_title", card.getTitle())
                .build());

        CardDTO cardDTO = CardDTO.from(card);
        Long newAssigneeId = card.getAssignedTo() != null ? card.getAssignedTo().getId() : null;
        eventPublisher.publishEvent(CardUpdatedAppEvent.builder()
                .boardId(card.getBoard().getId())
                .boardName(card.getBoard().getName())
                .cardId(card.getId())
                .cardTitle(card.getTitle())
                .assignedToUserId(newAssigneeId)
                // Only a change of assignee is worth notifying about, so the listener can tell a
                // reassignment from an edit to the title.
                .assigneeChanged(!Objects.equals(previousAssigneeId, newAssigneeId))
                .updatedByUserId(actingUserId)
                .cardDTO(cardDTO)
                .build());

        return cardDTO;
    }

    /**
     * Delete a card and close the gap its position left.
     *
     * @return the id of the board the card belonged to, so the cache key can be derived from the
     *         result — the same device {@code CommentService.deleteComment} uses. Callers are free
     *         to ignore it.
     */
    @Caching(evict = {
            @CacheEvict(value = "boards", key = "#result"),
            @CacheEvict(value = "boardSummaries", allEntries = true),
            // The thread of a deleted card would otherwise sit in Redis until its own TTL ran out.
            @CacheEvict(value = "comments", key = "#id")
    })
    @Transactional
    public Long deleteCard(Long id, Long actingUserId) {
        log.info("Deleting card with id: {}", id);

        Card card = cardRepository.findByIdWithDetails(id)
                .orElseThrow(() -> new ResourceNotFoundException("Card", "id", id));

        String cardTitle = card.getTitle();
        Long listId = card.getList().getId();
        Integer deletedPosition = card.getPosition();
        Board board = card.getBoard();
        Long boardId = board.getId();

        // Same lock the create and move paths take. Without it a concurrent insert computes its
        // position from rows this transaction is about to renumber.
        listRepository.findByIdForUpdate(listId)
                .orElseThrow(() -> new ResourceNotFoundException("List", "id", listId));

        cardRepository.delete(card);
        cardRepository.decrementPositionsAfter(listId, deletedPosition);

        log.info("Deleted card: {}", cardTitle);

        activityLogService.record(ActivityRecord.builder()
                .board(board)
                .userId(actingUserId)
                .type(ActivityType.CARD_DELETED)
                .description(String.format("Card '%s' was deleted", cardTitle))
                .detail("card_title", cardTitle)
                .build());

        eventPublisher.publishEvent(CardDeletedAppEvent.builder()
                .boardId(boardId)
                .cardId(id)
                .listId(listId)
                .build());

        return boardId;
    }

    /**
     * The assignee a request asks for.
     *
     * @throws ResourceNotFoundException if the id does not match a user — previously an unknown id
     *                                   silently left the card unassigned
     */
    private User resolveAssignee(Long assignedToId) {
        if (assignedToId == null) {
            return null;
        }
        return userRepository.findById(assignedToId)
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", assignedToId));
    }

    private static LocalDateTime atStartOfDay(LocalDate date) {
        return date == null ? null : date.atStartOfDay();
    }

    private void ensureBoardMembership(Board board, User user) {
        if (!boardMemberRepository.existsByBoardIdAndUserId(board.getId(), user.getId())) {
            boardMemberRepository.save(BoardMember.builder()
                    .board(board)
                    .user(user)
                    .role(BoardMemberRole.MEMBER)
                    .build());
            log.debug("Auto-added user {} as member of board {}", user.getUsername(), board.getId());
        }
    }

    private void logCardCreated(Card card, User creator) {
        activityLogService.record(ActivityRecord.builder()
                .board(card.getBoard())
                .userId(creator.getId())
                .type(ActivityType.CARD_CREATED)
                .description(String.format("Card '%s' was created in '%s' by %s",
                        card.getTitle(), card.getList().getName(), creator.getUsername()))
                .detail("card_title", card.getTitle())
                .detail("list_name", card.getList().getName())
                .detail("priority", card.getPriority().name())
                .detail("created_by", creator.getUsername())
                .build());
    }
}
