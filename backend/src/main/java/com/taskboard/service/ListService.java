package com.taskboard.service;

import com.taskboard.exception.ResourceNotFoundException;
import com.taskboard.model.dto.request.CreateListRequest;
import com.taskboard.model.dto.response.ListDTO;
import com.taskboard.model.entity.*;
import com.taskboard.repository.BoardRepository;
import com.taskboard.repository.ListRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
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
        return ListDTO.fromWithCards(list);
    }

    /**
     * Create a new list.
     */
    @CacheEvict(value = "boards", allEntries = true)
    @Transactional
    public ListDTO createList(CreateListRequest request) {
        log.info("Creating new list: {} for board: {}", request.name(), request.boardId());

        Board board = boardRepository.findByIdAndArchivedFalse(request.boardId())
                .orElseThrow(() -> new ResourceNotFoundException("Board", "id", request.boardId()));

        // Lock the board row to serialize concurrent list position calculations
        boardRepository.findByIdForUpdate(request.boardId())
                .orElseThrow(() -> new ResourceNotFoundException("Board", "id", request.boardId()));

        // Determine position
        Integer position = request.position();
        if (position == null) {
            position = listRepository.findMaxPositionByBoardId(request.boardId()) + 1;
        } else {
            // Shift existing lists if inserting at specific position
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
                .type(ActivityType.LIST_CREATED)
                .description(String.format("List '%s' was created", list.getName()))
                .detail("list_name", list.getName())
                .detail("position", list.getPosition())
                .build());

        return ListDTO.from(list);
    }

    /**
     * Update a list.
     */
    @CacheEvict(value = "boards", allEntries = true)
    @Transactional
    public ListDTO updateList(Long id, CreateListRequest request) {
        log.info("Updating list with id: {}", id);

        BoardList list = listRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("List", "id", id));

        list.setName(request.name());

        // Handle position change if specified
        if (request.position() != null && !request.position().equals(list.getPosition())) {
            // Reorder logic would go here
            list.setPosition(request.position());
        }

        list = listRepository.save(list);
        log.info("Updated list: {}", list.getName());

        activityLogService.record(ActivityRecord.builder()
                .board(list.getBoard())
                .type(ActivityType.LIST_UPDATED)
                .description(String.format("List '%s' was updated", list.getName()))
                .detail("list_name", list.getName())
                .build());

        return ListDTO.from(list);
    }

    /**
     * Delete a list.
     */
    @CacheEvict(value = "boards", allEntries = true)
    @Transactional
    public void deleteList(Long id) {
        log.info("Deleting list with id: {}", id);

        BoardList list = listRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("List", "id", id));

        String listName = list.getName();
        Board board = list.getBoard();
        Integer deletedPosition = list.getPosition();

        listRepository.delete(list);

        // Reorder remaining lists
        listRepository.decrementPositionsAfter(board.getId(), deletedPosition);

        log.info("Deleted list: {}", listName);

        activityLogService.record(ActivityRecord.builder()
                .board(board)
                .type(ActivityType.LIST_DELETED)
                .description(String.format("List '%s' was deleted", listName))
                .detail("list_name", listName)
                .build());
    }

    /**
     * Count all lists in the system (used by analytics).
     */
    @Transactional(readOnly = true)
    public long countAllLists() {
        return listRepository.count();
    }
}

