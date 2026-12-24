package com.taskboard.service;

import com.taskboard.model.dto.response.BoardMemberDTO;
import com.taskboard.model.entity.Board;
import com.taskboard.model.entity.BoardMember;
import com.taskboard.model.entity.BoardMemberRole;
import com.taskboard.model.entity.User;
import com.taskboard.repository.BoardMemberRepository;
import com.taskboard.repository.BoardRepository;
import com.taskboard.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * Ordering of a board's members now lives here alone — {@code BoardService} delegates to it rather
 * than keeping a second copy of the query, sort and mapping.
 */
@ExtendWith(MockitoExtension.class)
class BoardMemberServiceTest {

    @Mock
    private BoardMemberRepository boardMemberRepository;

    @Mock
    private BoardRepository boardRepository;

    @Mock
    private UserRepository userRepository;

    @InjectMocks
    private BoardMemberService boardMemberService;

    @Test
    void getMembers_ShouldReturnMostPrivilegedFirstThenByUsername() {
        Board board = Board.builder().id(1L).name("Test Board").build();
        User owner = User.builder().id(1L).username("owner").fullName("The Owner").build();
        User editor = User.builder().id(2L).username("editor").fullName("An Editor").build();
        User member = User.builder().id(3L).username("alice").fullName("Alice").build();

        // Deliberately supplied in the wrong order, so a missing sort would show up.
        when(boardMemberRepository.findByBoardIdWithUser(1L)).thenReturn(List.of(
                BoardMember.builder().id(3L).board(board).user(member)
                        .role(BoardMemberRole.MEMBER).build(),
                BoardMember.builder().id(1L).board(board).user(owner)
                        .role(BoardMemberRole.OWNER).build(),
                BoardMember.builder().id(2L).board(board).user(editor)
                        .role(BoardMemberRole.EDITOR).build()));

        List<BoardMemberDTO> result = boardMemberService.getMembers(1L);

        assertThat(result)
                .extracting(dto -> dto.username() + ":" + dto.role())
                .containsExactly("owner:OWNER", "editor:EDITOR", "alice:MEMBER");
    }
}
