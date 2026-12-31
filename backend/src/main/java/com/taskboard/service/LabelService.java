package com.taskboard.service;

import com.taskboard.exception.ResourceNotFoundException;
import com.taskboard.model.dto.request.CreateLabelRequest;
import com.taskboard.model.dto.response.LabelDTO;
import com.taskboard.model.entity.Board;
import com.taskboard.model.entity.Card;
import com.taskboard.model.entity.Label;
import com.taskboard.repository.BoardRepository;
import com.taskboard.repository.CardRepository;
import com.taskboard.repository.LabelRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Service for label operations.
 * Handles CRUD for board-scoped labels and assignment/removal on cards.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LabelService {

    private final LabelRepository labelRepository;
    private final BoardRepository boardRepository;
    private final CardRepository cardRepository;

    /**
     * Get all labels for a board.
     */
    @Transactional(readOnly = true)
    public List<LabelDTO> getLabelsByBoardId(Long boardId) {
        log.debug("Fetching labels for board: {}", boardId);
        if (!boardRepository.existsById(boardId)) {
            throw new ResourceNotFoundException("Board", "id", boardId);
        }
        return labelRepository.findByBoardIdOrderByNameAsc(boardId).stream()
                .map(LabelDTO::from)
                .toList();
    }

    /**
     * Create a new label for a board.
     */
    @Caching(evict = {
            @CacheEvict(value = "boards", key = "#boardId"),
            @CacheEvict(value = "boardSummaries", allEntries = true)
    })
    @Transactional
    public LabelDTO createLabel(Long boardId, CreateLabelRequest request) {
        log.info("Creating label '{}' for board: {}", request.name(), boardId);

        Board board = boardRepository.findByIdAndArchivedFalse(boardId)
                .orElseThrow(() -> new ResourceNotFoundException("Board", "id", boardId));

        if (labelRepository.existsByBoardIdAndName(boardId, request.name())) {
            throw new IllegalArgumentException("A label with name '" + request.name() + "' already exists in this board");
        }

        Label label = Label.builder()
                .name(request.name())
                .color(request.color() != null ? request.color() : CreateLabelRequest.DEFAULT_COLOR)
                .board(board)
                .build();

        label = labelRepository.save(label);
        log.info("Created label with id: {}", label.getId());
        return LabelDTO.from(label);
    }

    /**
     * Update an existing label.
     */
    @Caching(evict = {
            @CacheEvict(value = "boards", key = "#result.boardId()"),
            @CacheEvict(value = "boardSummaries", allEntries = true)
    })
    @Transactional
    public LabelDTO updateLabel(Long labelId, CreateLabelRequest request) {
        log.info("Updating label with id: {}", labelId);

        Label label = labelRepository.findByIdWithBoard(labelId)
                .orElseThrow(() -> new ResourceNotFoundException("Label", "id", labelId));

        // Check uniqueness if name changed
        if (!label.getName().equals(request.name())
                && labelRepository.existsByBoardIdAndName(label.getBoard().getId(), request.name())) {
            throw new IllegalArgumentException("A label with name '" + request.name() + "' already exists in this board");
        }

        label.setName(request.name());
        // Null means the client did not supply a colour, so the stored one is kept. This relies on
        // CreateLabelRequest not defaulting it — see the note on CreateLabelRequest.DEFAULT_COLOR.
        if (request.color() != null) {
            label.setColor(request.color());
        }

        label = labelRepository.save(label);
        log.info("Updated label: {}", label.getName());
        return LabelDTO.from(label);
    }

    /**
     * Delete a label.
     *
     * @return the id of the board the label belonged to, so the cache key can be derived from the
     *         result — the same device {@code CommentService.deleteComment} uses. Callers are free
     *         to ignore it.
     */
    @Caching(evict = {
            @CacheEvict(value = "boards", key = "#result"),
            @CacheEvict(value = "boardSummaries", allEntries = true)
    })
    @Transactional
    public Long deleteLabel(Long labelId) {
        log.info("Deleting label with id: {}", labelId);

        // Fetched with its board so reading the board id below costs no extra select.
        Label label = labelRepository.findByIdWithBoard(labelId)
                .orElseThrow(() -> new ResourceNotFoundException("Label", "id", labelId));
        Long boardId = label.getBoard().getId();

        labelRepository.delete(label);
        log.info("Deleted label: {}", label.getName());

        return boardId;
    }

    /**
     * Assign a label to a card.
     *
     * @return the id of the board both belong to, so the cache key can be derived from the result.
     *         Callers are free to ignore it.
     */
    @Caching(evict = {
            @CacheEvict(value = "boards", key = "#result"),
            @CacheEvict(value = "boardSummaries", allEntries = true)
    })
    @Transactional
    public Long assignLabelToCard(Long cardId, Long labelId) {
        log.info("Assigning label {} to card {}", labelId, cardId);

        Card card = cardRepository.findByIdWithDetails(cardId)
                .orElseThrow(() -> new ResourceNotFoundException("Card", "id", cardId));

        Label label = labelRepository.findByIdWithBoard(labelId)
                .orElseThrow(() -> new ResourceNotFoundException("Label", "id", labelId));

        // Verify label and card belong to the same board
        if (!card.getBoard().getId().equals(label.getBoard().getId())) {
            throw new IllegalArgumentException("Label and card must belong to the same board");
        }

        card.getLabels().add(label);
        cardRepository.save(card);
        log.info("Assigned label '{}' to card '{}'", label.getName(), card.getTitle());

        return card.getBoard().getId();
    }

    /**
     * Remove a label from a card.
     *
     * @return the id of the card's board, so the cache key can be derived from the result. Callers
     *         are free to ignore it.
     */
    @Caching(evict = {
            @CacheEvict(value = "boards", key = "#result"),
            @CacheEvict(value = "boardSummaries", allEntries = true)
    })
    @Transactional
    public Long removeLabelFromCard(Long cardId, Long labelId) {
        log.info("Removing label {} from card {}", labelId, cardId);

        Card card = cardRepository.findByIdWithDetails(cardId)
                .orElseThrow(() -> new ResourceNotFoundException("Card", "id", cardId));

        Label label = labelRepository.findById(labelId)
                .orElseThrow(() -> new ResourceNotFoundException("Label", "id", labelId));

        card.getLabels().remove(label);
        cardRepository.save(card);
        log.info("Removed label '{}' from card '{}'", label.getName(), card.getTitle());

        return card.getBoard().getId();
    }

    /**
     * Get labels for a specific card.
     */
    @Transactional(readOnly = true)
    public List<LabelDTO> getLabelsForCard(Long cardId) {
        Card card = cardRepository.findByIdWithDetails(cardId)
                .orElseThrow(() -> new ResourceNotFoundException("Card", "id", cardId));

        return card.getLabels().stream()
                .map(LabelDTO::from)
                .toList();
    }

}

