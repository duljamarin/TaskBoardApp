package com.taskboard.service;

import com.taskboard.exception.ResourceNotFoundException;
import com.taskboard.model.dto.request.CreateListRequest;
import com.taskboard.model.dto.request.UpdateListRequest;
import com.taskboard.model.dto.response.ListDTO;
import com.taskboard.model.entity.*;
import com.taskboard.repository.BoardRepository;
import com.taskboard.repository.CardRepository;
import com.taskboard.repository.ListRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Service for list operations.
 * Handles CRUD operations for board lists.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ListService {

    private final ListRepository listRepository;
    private final BoardRepository boardRepository;
    private final CardRepository cardRepository;
    private final ActivityLogService activityLogService;

    /**
     * Get all lists for a board.
     */
    @Transactional(readOnly = true)
    public List<ListDTO> getListsByBoardId(Long boardId) {
        log.debug("Fetching lists for board: {}", boardId);

        // Verify board exists
        if (!boardRepository.existsById(boardId)) {
            throw new ResourceNotFoundException("Board", "id", boardId);
        }

        return listRepository.findByBoardIdOrderByPositionAsc(boardId).stream()
                .map(ListDTO::from)
                .toList();
    }

    /**
     * Get a single list by ID.
     */
    @Transactional(readOnly = true)
    public ListDTO getListById(Long id) {
        log.debug("Fetching list with id: {}", id);
        BoardList list = listRepository.findByIdWithCards(id)
                .orElseThrow(() -> new ResourceNotFoundException("List", "id", id));

        // ListDTO.fromWithCards maps every card through CardDTO.from, which reads the lazy
        // assignee and labels. Warm both in one query rather than folding the fetches into
        // findByIdWithCards, where the cards bag and the labels set would multiply out.
        cardRepository.findByListIdWithDetails(id);

        return ListDTO.fromWithCards(list);
    }

    /**
     * Create a new list.
     */
    @Caching(evict = {
            @CacheEvict(value = "boards", key = "#request.boardId()"),
            @CacheEvict(value = "boardSummaries", allEntries = true)
    })
    @Transactional
    public ListDTO createList(CreateListRequest request, Long actingUserId) {
        log.info("Creating new list: {} for board: {}", request.name(), request.boardId());

        Board board = boardRepository.findByIdAndArchivedFalse(request.boardId())
                .orElseThrow(() -> new ResourceNotFoundException("Board", "id", request.boardId()));

        // Lock the board row to serialize concurrent list position calculations
        boardRepository.findByIdForUpdate(request.boardId())
                .orElseThrow(() -> new ResourceNotFoundException("Board", "id", request.boardId()));

        int listCount = (int) listRepository.countByBoardId(request.boardId());
        int position;
        if (request.position() == null) {
            position = listCount;
        } else {
            // Clamped so a position past the end cannot leave a gap in the 0..n-1 range the
            // shift queries rely on.
            position = Math.min(request.position(), listCount);
            listRepository.incrementPositionsFrom(request.boardId(), position);
        }

        BoardList list = BoardList.builder()
                .name(request.name())
                .board(board)
                .position(position)
                .build();

        list = listRepository.save(list);
        log.info("Created list with id: {}", list.getId());

        activityLogService.record(ActivityRecord.builder()
                .board(board)
                .userId(actingUserId)
                .type(ActivityType.LIST_CREATED)
                .description(String.format("List '%s' was created", list.getName()))
                .detail("list_name", list.getName())
                .detail("position", list.getPosition())
                .build());

        return ListDTO.from(list);
    }

    /**
     * Update a list's name and, if given, its position.
     *
     * <p>A position change renumbers the lists in between, so the board keeps a contiguous
     * ordering. Setting the field without shifting its siblings — as this method used to do —
     * left two lists claiming the same position.
     */
    @Caching(evict = {
            @CacheEvict(value = "boards", key = "#result.boardId()"),
            @CacheEvict(value = "boardSummaries", allEntries = true)
    })
    @Transactional
    public ListDTO updateList(Long id, UpdateListRequest request, Long actingUserId) {
        log.info("Updating list with id: {}", id);

        BoardList list = listRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("List", "id", id));
        Long boardId = list.getBoard().getId();

        list.setName(request.name());

        if (request.position() != null && !request.position().equals(list.getPosition())) {
            reposition(list, boardId, request.position());
        }

        list = listRepository.save(list);
        log.info("Updated list: {}", list.getName());

        activityLogService.record(ActivityRecord.builder()
                .board(list.getBoard())
                .userId(actingUserId)
                .type(ActivityType.LIST_UPDATED)
                .description(String.format("List '%s' was updated", list.getName()))
                .detail("list_name", list.getName())
                .build());

        return ListDTO.from(list);
    }

    /**
     * Delete a list and close the gap its position left.
     *
     * @return the id of the board the list belonged to, so the cache key can be derived from the
     *         result. Callers are free to ignore it.
     */
    @Caching(evict = {
            @CacheEvict(value = "boards", key = "#result"),
            @CacheEvict(value = "boardSummaries", allEntries = true)
    })
    @Transactional
    public Long deleteList(Long id, Long actingUserId) {
        log.info("Deleting list with id: {}", id);

        BoardList list = listRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("List", "id", id));

        String listName = list.getName();
        Board board = list.getBoard();
        Integer deletedPosition = list.getPosition();

        // Same board lock the create path takes, so a concurrent create cannot pick a position
        // from rows this transaction is about to renumber.
        boardRepository.findByIdForUpdate(board.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Board", "id", board.getId()));

        listRepository.delete(list);

        // Reorder remaining lists
        listRepository.decrementPositionsAfter(board.getId(), deletedPosition);

        log.info("Deleted list: {}", listName);

        activityLogService.record(ActivityRecord.builder()
                .board(board)
                .userId(actingUserId)
                .type(ActivityType.LIST_DELETED)
                .description(String.format("List '%s' was deleted", listName))
                .detail("list_name", listName)
                .build());

        return board.getId();
    }

    /**
     * Count all lists in the system (used by analytics).
     */
    @Transactional(readOnly = true)
    public long countAllLists() {
        return listRepository.count();
    }

    /**
     * Move a list to {@code requestedPosition}, shifting everything in between.
     */
    private void reposition(BoardList list, Long boardId, int requestedPosition) {
        // The board lock serializes this against other position changes on the same board.
        boardRepository.findByIdForUpdate(boardId)
                .orElseThrow(() -> new ResourceNotFoundException("Board", "id", boardId));

        int oldPosition = list.getPosition();
        int lastPosition = Math.max(0, (int) listRepository.countByBoardId(boardId) - 1);
        int newPosition = Math.min(requestedPosition, lastPosition);
        if (newPosition == oldPosition) {
            return;
        }

        if (newPosition > oldPosition) {
            listRepository.shiftDownBetween(boardId, oldPosition, newPosition);
        } else {
            listRepository.shiftUpBetween(boardId, oldPosition, newPosition);
        }
        list.setPosition(newPosition);
    }
}
