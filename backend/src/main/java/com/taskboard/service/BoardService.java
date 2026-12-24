package com.taskboard.service;

import com.taskboard.exception.ResourceNotFoundException;
import com.taskboard.model.dto.request.CreateBoardRequest;
import com.taskboard.model.dto.request.UpdateBoardRequest;
import com.taskboard.model.dto.response.BoardDTO;
import com.taskboard.model.dto.response.BoardMemberDTO;
import com.taskboard.model.entity.*;
import com.taskboard.repository.BoardMemberRepository;
import com.taskboard.repository.BoardRepository;
import com.taskboard.repository.UserRepository;
import com.taskboard.service.event.BoardCreatedAppEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Service for board operations.
 * Handles CRUD operations with caching and event publishing.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BoardService {

    private final BoardRepository boardRepository;
    private final BoardMemberRepository boardMemberRepository;
    private final BoardMemberService boardMemberService;
    private final UserRepository userRepository;
    private final ActivityLogService activityLogService;
    private final ApplicationEventPublisher eventPublisher;

    @Cacheable(value = "boardSummaries",
            key = "'user:' + #userId + ':elevated:' + #isAdminOrModerator")
    @Transactional(readOnly = true)
    public List<BoardDTO> getAllBoards(Long userId, boolean isAdminOrModerator) {
        log.debug("Fetching boards for user {} (admin/mod: {})", userId, isAdminOrModerator);

        List<Board> boards = isAdminOrModerator
                ? boardRepository.findAllByArchivedFalseWithLists()
                : boardRepository.findByMemberUserIdAndArchivedFalseWithLists(userId);

        if (boards.isEmpty()) {
            return List.of();
        }

        // Batch-fetch cards, their labels and assignees, and members for ALL boards in one query
        // each (fixes N+1). The first two are called for their effect on the persistence context.
        List<Long> boardIds = boards.stream().map(Board::getId).toList();
        boardRepository.findListsWithCardsByBoardIds(boardIds);
        boardRepository.findCardsWithLabelsAndAssigneesByBoardIds(boardIds);
        Map<Long, List<BoardMemberDTO>> membersByBoardId = membersByBoardId(boardIds);

        return boards.stream()
                .map(board -> BoardDTO.fromWithDetails(board,
                        membersByBoardId.getOrDefault(board.getId(), List.of())))
                .toList();
    }

    @Cacheable(value = "boards", key = "#id")
    @Transactional(readOnly = true)
    public BoardDTO getBoardById(Long id) {
        log.debug("Fetching board with id: {}", id);

        Board board = boardRepository.findByIdWithListsAndCards(id)
                .orElseThrow(() -> new ResourceNotFoundException("Board", "id", id));

        if (!board.getLists().isEmpty()) {
            boardRepository.findListsWithCardsByBoardId(id);
            boardRepository.findCardsWithLabelsAndAssigneesByBoardIds(List.of(id));
        }

        return BoardDTO.fromWithDetails(board, members(id));
    }

    // A brand-new id has no "boards" entry to evict, so only the per-user lists need clearing.
    @CacheEvict(value = "boardSummaries", allEntries = true)
    @Transactional
    public BoardDTO createBoard(CreateBoardRequest request, Long ownerId) {
        log.info("Creating new board: {} for user: {}", request.name(), ownerId);

        User owner = userRepository.findById(ownerId)
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", ownerId));

        Board board = Board.builder()
                .name(request.name())
                .description(request.description())
                .color(request.color())
                .owner(owner)
                .archived(false)
                .build();

        board = boardRepository.save(board);
        log.info("Created board with id: {} for user: {}", board.getId(), owner.getUsername());

        BoardMember ownerMember = BoardMember.builder()
                .board(board)
                .user(owner)
                .role(BoardMemberRole.OWNER)
                .build();
        boardMemberRepository.save(ownerMember);

        logBoardCreated(board, owner);

        eventPublisher.publishEvent(BoardCreatedAppEvent.builder()
                .boardId(board.getId())
                .boardName(board.getName())
                .description(board.getDescription())
                .color(board.getColor())
                .createdByUserId(owner.getId())
                .createdByUsername(owner.getUsername())
                .build());

        // The owner is the board's only member at this point — no need to query for it.
        return BoardDTO.fromWithMembers(board, List.of(BoardMemberDTO.from(ownerMember)));
    }

    @Caching(evict = {
            @CacheEvict(value = "boards", key = "#id"),
            @CacheEvict(value = "boardSummaries", allEntries = true)
    })
    @Transactional
    public BoardDTO updateBoard(Long id, UpdateBoardRequest request, Long actingUserId) {
        log.info("Updating board with id: {}", id);

        Board board = boardRepository.findByIdAndArchivedFalse(id)
                .orElseThrow(() -> new ResourceNotFoundException("Board", "id", id));

        board.setName(request.name());
        board.setDescription(request.description());
        if (request.color() != null) {
            board.setColor(request.color());
        }

        board = boardRepository.save(board);
        log.info("Updated board: {}", board.getName());

        activityLogService.record(ActivityRecord.builder()
                .board(board)
                .userId(actingUserId)
                .type(ActivityType.BOARD_UPDATED)
                .description(String.format("Board '%s' was updated", board.getName()))
                .detail("board_name", board.getName())
                .build());

        return BoardDTO.fromWithMembers(board, members(id));
    }

    @Caching(evict = {
            @CacheEvict(value = "boards", key = "#id"),
            @CacheEvict(value = "boardSummaries", allEntries = true)
    })
    @Transactional
    public void deleteBoard(Long id, Long actingUserId) {
        log.info("Archiving board with id: {}", id);

        Board board = boardRepository.findByIdAndArchivedFalse(id)
                .orElseThrow(() -> new ResourceNotFoundException("Board", "id", id));

        board.setArchived(true);
        boardRepository.save(board);

        log.info("Archived board: {}", board.getName());

        activityLogService.record(ActivityRecord.builder()
                .board(board)
                .userId(actingUserId)
                .type(ActivityType.BOARD_ARCHIVED)
                .description(String.format("Board '%s' was archived", board.getName()))
                .detail("board_name", board.getName())
                .build());
    }

    /**
     * Members of one board, most privileged role first then by username.
     *
     * <p>Delegated rather than repeated: {@link BoardMemberService#getMembers} is the same query,
     * sort and mapping, and having two copies meant a change to the ordering had to be made twice.
     * The batch variant below has no counterpart there, so it stays.
     */
    private List<BoardMemberDTO> members(Long boardId) {
        return boardMemberService.getMembers(boardId);
    }

    /**
     * Members of several boards, keyed by board id, each list ordered as {@link #members(Long)}.
     */
    private Map<Long, List<BoardMemberDTO>> membersByBoardId(List<Long> boardIds) {
        return boardMemberRepository.findByBoardIdInWithUser(boardIds).stream()
                .sorted(BoardMember.MOST_PRIVILEGED_FIRST)
                .collect(Collectors.groupingBy(
                        member -> member.getBoard().getId(),
                        Collectors.mapping(BoardMemberDTO::from, Collectors.toUnmodifiableList())));
    }

    private void logBoardCreated(Board board, User creator) {
        activityLogService.record(ActivityRecord.builder()
                .board(board)
                .userId(creator.getId())
                .type(ActivityType.BOARD_CREATED)
                .description(String.format("Board '%s' was created", board.getName()))
                .detail("board_name", board.getName())
                .detail("color", board.getColor())
                .build());
    }
}
