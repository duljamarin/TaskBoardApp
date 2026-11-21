package com.taskboard.service;

import com.taskboard.exception.ResourceNotFoundException;
import com.taskboard.model.dto.request.CreateBoardRequest;
import com.taskboard.model.dto.response.BoardDTO;
import com.taskboard.model.entity.Board;
import com.taskboard.model.entity.BoardMember;
import com.taskboard.model.entity.ActivityType;
import com.taskboard.model.entity.BoardMemberRole;
import com.taskboard.model.entity.User;
import com.taskboard.repository.BoardMemberRepository;
import com.taskboard.repository.BoardRepository;
import com.taskboard.repository.UserRepository;
import com.taskboard.service.event.BoardCreatedAppEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BoardServiceTest {

    @Mock
    private BoardRepository boardRepository;

    @Mock
    private BoardMemberRepository boardMemberRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private ActivityLogService activityLogService;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @InjectMocks
    private BoardService boardService;

    private Board testBoard;
    private User testUser;

    @BeforeEach
    void setUp() {
        testUser = User.builder()
                .id(1L)
                .username("testuser")
                .email("test@example.com")
                .fullName("Test User")
                .active(true)
                .build();

        testBoard = Board.builder()
                .id(1L)
                .name("Test Board")
                .description("Test Description")
                .color("#3498db")
                .owner(testUser)
                .archived(false)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
    }

    @Test
    void getAllBoards_AsAdmin_ShouldReturnAllNonArchivedBoards() {
        List<Board> boards = List.of(testBoard);
        when(boardRepository.findAllByArchivedFalseWithLists()).thenReturn(boards);

        List<BoardDTO> result = boardService.getAllBoards(1L, true);

        assertThat(result).hasSize(1);
        assertThat(result.getFirst().name()).isEqualTo("Test Board");
        verify(boardRepository).findAllByArchivedFalseWithLists();
    }

    @Test
    void getAllBoards_AsRegularUser_ShouldReturnOnlyMemberBoards() {
        List<Board> boards = List.of(testBoard);
        when(boardRepository.findByMemberUserIdAndArchivedFalseWithLists(1L)).thenReturn(boards);

        List<BoardDTO> result = boardService.getAllBoards(1L, false);

        assertThat(result).hasSize(1);
        assertThat(result.getFirst().name()).isEqualTo("Test Board");
        verify(boardRepository).findByMemberUserIdAndArchivedFalseWithLists(1L);
        verify(boardRepository, never()).findAllByArchivedFalseWithLists();
    }

    @Test
    void getBoardById_WithValidId_ShouldReturnBoard() {
        when(boardRepository.findByIdWithListsAndCards(1L)).thenReturn(Optional.of(testBoard));

        BoardDTO result = boardService.getBoardById(1L);

        assertThat(result).isNotNull();
        assertThat(result.name()).isEqualTo("Test Board");
    }

    @Test
    void getBoardById_WithInvalidId_ShouldThrowException() {
        when(boardRepository.findByIdWithListsAndCards(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> boardService.getBoardById(99L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Board");
    }

    @Test
    void createBoard_ShouldCreateAndReturnBoard() {
        CreateBoardRequest request = CreateBoardRequest.builder()
                .name("New Board")
                .description("New Description")
                .color("#e74c3c")
                .build();

        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));
        when(boardRepository.save(any(Board.class))).thenReturn(testBoard);

        BoardDTO result = boardService.createBoard(request, 1L);

        assertThat(result).isNotNull();
        verify(userRepository).findById(1L);
        verify(boardRepository).save(any(Board.class));
        verify(boardMemberRepository).save(any(BoardMember.class));
        verify(eventPublisher).publishEvent(any(BoardCreatedAppEvent.class));

        // The creator is returned as the board's owning member, without an extra query.
        assertThat(result.members()).singleElement().satisfies(member -> {
            assertThat(member.userId()).isEqualTo(1L);
            assertThat(member.username()).isEqualTo("testuser");
            assertThat(member.role()).isEqualTo(BoardMemberRole.OWNER.name());
        });
        verify(boardMemberRepository, never()).findByBoardIdWithUser(anyLong());
    }

    @Test
    void getBoardById_ShouldIncludeMembersOwnerFirst() {
        User other = User.builder()
                .id(2L)
                .username("anotheruser")
                .fullName("Another User")
                .active(true)
                .build();

        when(boardRepository.findByIdWithListsAndCards(1L)).thenReturn(Optional.of(testBoard));
        when(boardMemberRepository.findByBoardIdWithUser(1L)).thenReturn(List.of(
                BoardMember.builder().id(2L).board(testBoard).user(other)
                        .role(BoardMemberRole.MEMBER).build(),
                BoardMember.builder().id(1L).board(testBoard).user(testUser)
                        .role(BoardMemberRole.OWNER).build()));

        BoardDTO result = boardService.getBoardById(1L);

        assertThat(result.members())
                .extracting(member -> member.username() + ":" + member.role())
                .containsExactly("testuser:OWNER", "anotheruser:MEMBER");
    }

    @Test
    void deleteBoard_ShouldArchiveBoard() {
        when(boardRepository.findByIdAndArchivedFalse(1L)).thenReturn(Optional.of(testBoard));
        when(boardRepository.save(any(Board.class))).thenReturn(testBoard);
        when(userRepository.getReferenceById(1L)).thenReturn(testUser);

        boardService.deleteBoard(1L, 1L);

        verify(boardRepository).save(argThat(Board::isArchived));

        // The archival is attributed to the acting user, by reference rather than a select.
        verify(userRepository).getReferenceById(1L);
        verify(userRepository, never()).findById(anyLong());
        verify(activityLogService).record(argThat(record ->
                record.type() == ActivityType.BOARD_ARCHIVED
                        && record.board() == testBoard
                        && record.user() == testUser));
    }
}

