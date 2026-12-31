package com.taskboard.security;

import com.taskboard.exception.ResourceNotFoundException;
import com.taskboard.model.entity.BoardMemberRole;
import com.taskboard.repository.BoardMemberRepository;
import com.taskboard.repository.BoardRepository;
import com.taskboard.repository.CardRepository;
import com.taskboard.repository.CommentRepository;
import com.taskboard.repository.LabelRepository;
import com.taskboard.repository.ListRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link AuthorizationService}.
 *
 * <p>Every method here is reached from a SpEL expression in {@code @PreAuthorize}, where the only
 * thing Spring Security looks at is the returned boolean. A method that answers {@code true} for a
 * user who is not on the board opens the resource to everyone, so each check is pinned from both
 * sides: the role that should pass, and the role that should not.
 */
@ExtendWith(MockitoExtension.class)
class AuthorizationServiceTest {

    private static final Long BOARD_ID = 10L;
    private static final Long LIST_ID = 20L;
    private static final Long CARD_ID = 30L;
    private static final Long LABEL_ID = 40L;
    private static final Long COMMENT_ID = 50L;

    private static final Long USER_ID = 1L;
    private static final Long ADMIN_ID = 2L;
    private static final Long MODERATOR_ID = 3L;

    /** Required by the constructor; {@code AuthorizationService} itself never reads it. */
    @Mock
    private BoardRepository boardRepository;

    @Mock
    private BoardMemberRepository boardMemberRepository;

    @Mock
    private ListRepository listRepository;

    @Mock
    private CardRepository cardRepository;

    @Mock
    private CommentRepository commentRepository;

    @Mock
    private LabelRepository labelRepository;

    @InjectMocks
    private AuthorizationService authorizationService;

    private UserPrincipal regularUser;
    private UserPrincipal adminUser;
    private UserPrincipal moderatorUser;

    @BeforeEach
    void setUp() {
        regularUser = principal(USER_ID, "testuser", "ROLE_USER");
        adminUser = principal(ADMIN_ID, "adminuser", "ROLE_ADMIN");
        moderatorUser = principal(MODERATOR_ID, "moduser", "ROLE_MODERATOR");
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    // --- canAccessBoard(boardId) ---

    @Test
    void canAccessBoard_AsBoardMember_ShouldReturnTrue() {
        authenticate(regularUser);
        when(boardMemberRepository.existsByBoardIdAndUserId(BOARD_ID, USER_ID)).thenReturn(true);

        assertThat(authorizationService.canAccessBoard(BOARD_ID)).isTrue();
    }

    @Test
    void canAccessBoard_AsNonMember_ShouldReturnFalse() {
        authenticate(regularUser);
        when(boardMemberRepository.existsByBoardIdAndUserId(BOARD_ID, USER_ID)).thenReturn(false);

        assertThat(authorizationService.canAccessBoard(BOARD_ID)).isFalse();
    }

    @Test
    void canAccessBoard_AsAdmin_ShouldReturnTrueWithoutMembershipLookup() {
        authenticate(adminUser);

        assertThat(authorizationService.canAccessBoard(BOARD_ID)).isTrue();

        // The admin bypass short-circuits before the membership query, so an admin reading a board
        // they are not a member of costs nothing and cannot be refused by a missing row.
        verify(boardMemberRepository, never()).existsByBoardIdAndUserId(anyLong(), anyLong());
    }

    @Test
    void canAccessBoard_AsModerator_ShouldReturnTrue() {
        authenticate(moderatorUser);

        assertThat(authorizationService.canAccessBoard(BOARD_ID)).isTrue();
    }

    @Test
    void canAccessBoard_WhenUnauthenticated_ShouldReturnFalse() {
        assertThat(authorizationService.canAccessBoard(BOARD_ID)).isFalse();

        // An empty security context must be a refusal, never a lookup against a null user id.
        verifyNoInteractions(boardMemberRepository);
    }

    @Test
    void canAccessBoard_WithNonUserPrincipalInContext_ShouldReturnFalse() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("anonymousUser", null,
                        List.of(new SimpleGrantedAuthority("ROLE_USER"))));

        assertThat(authorizationService.canAccessBoard(BOARD_ID)).isFalse();

        verifyNoInteractions(boardMemberRepository);
    }

    // --- canModifyBoard(boardId) ---

    @Test
    void canModifyBoard_AsOwner_ShouldReturnTrue() {
        authenticate(regularUser);
        when(boardMemberRepository.findRoleByBoardIdAndUserId(BOARD_ID, USER_ID))
                .thenReturn(Optional.of(BoardMemberRole.OWNER));

        assertThat(authorizationService.canModifyBoard(BOARD_ID)).isTrue();
    }

    @Test
    void canModifyBoard_AsEditor_ShouldReturnTrue() {
        authenticate(regularUser);
        when(boardMemberRepository.findRoleByBoardIdAndUserId(BOARD_ID, USER_ID))
                .thenReturn(Optional.of(BoardMemberRole.EDITOR));

        assertThat(authorizationService.canModifyBoard(BOARD_ID)).isTrue();
    }

    /**
     * MEMBER is read access plus card assignment; it must not reach the content-modifying
     * endpoints. This is the case that distinguishes {@code canModifyBoard} from
     * {@code canAccessBoard} — if it passed, every reader could edit.
     */
    @Test
    void canModifyBoard_AsPlainMember_ShouldReturnFalse() {
        authenticate(regularUser);
        when(boardMemberRepository.findRoleByBoardIdAndUserId(BOARD_ID, USER_ID))
                .thenReturn(Optional.of(BoardMemberRole.MEMBER));

        assertThat(authorizationService.canModifyBoard(BOARD_ID)).isFalse();
    }

    @Test
    void canModifyBoard_AsNonMember_ShouldReturnFalse() {
        authenticate(regularUser);
        when(boardMemberRepository.findRoleByBoardIdAndUserId(BOARD_ID, USER_ID))
                .thenReturn(Optional.empty());

        assertThat(authorizationService.canModifyBoard(BOARD_ID)).isFalse();
    }

    @Test
    void canModifyBoard_AsAdmin_ShouldReturnTrueWithoutRoleLookup() {
        authenticate(adminUser);

        assertThat(authorizationService.canModifyBoard(BOARD_ID)).isTrue();

        verify(boardMemberRepository, never()).findRoleByBoardIdAndUserId(anyLong(), anyLong());
    }

    // --- canDeleteBoard(boardId) ---

    @Test
    void canDeleteBoard_AsOwner_ShouldReturnTrue() {
        authenticate(regularUser);
        when(boardMemberRepository.findRoleByBoardIdAndUserId(BOARD_ID, USER_ID))
                .thenReturn(Optional.of(BoardMemberRole.OWNER));

        assertThat(authorizationService.canDeleteBoard(BOARD_ID)).isTrue();
    }

    /**
     * Archiving a board is OWNER-only, so the role immediately below it has to be refused even
     * though it may modify every list and card the board holds.
     */
    @Test
    void canDeleteBoard_AsEditor_ShouldReturnFalse() {
        authenticate(regularUser);
        when(boardMemberRepository.findRoleByBoardIdAndUserId(BOARD_ID, USER_ID))
                .thenReturn(Optional.of(BoardMemberRole.EDITOR));

        assertThat(authorizationService.canDeleteBoard(BOARD_ID)).isFalse();
    }

    @Test
    void canDeleteBoard_AsPlainMember_ShouldReturnFalse() {
        authenticate(regularUser);
        when(boardMemberRepository.findRoleByBoardIdAndUserId(BOARD_ID, USER_ID))
                .thenReturn(Optional.of(BoardMemberRole.MEMBER));

        assertThat(authorizationService.canDeleteBoard(BOARD_ID)).isFalse();
    }

    @Test
    void canDeleteBoard_AsAdmin_ShouldReturnTrue() {
        authenticate(adminUser);

        assertThat(authorizationService.canDeleteBoard(BOARD_ID)).isTrue();
    }

    // --- canAccessList / canModifyList ---

    @Test
    void canAccessList_AsBoardMember_ShouldReturnTrue() {
        authenticate(regularUser);
        when(listRepository.findBoardIdByListId(LIST_ID)).thenReturn(Optional.of(BOARD_ID));
        when(boardMemberRepository.existsByBoardIdAndUserId(BOARD_ID, USER_ID)).thenReturn(true);

        assertThat(authorizationService.canAccessList(LIST_ID)).isTrue();
    }

    @Test
    void canAccessList_AsNonMemberOfTheOwningBoard_ShouldReturnFalse() {
        authenticate(regularUser);
        when(listRepository.findBoardIdByListId(LIST_ID)).thenReturn(Optional.of(BOARD_ID));
        when(boardMemberRepository.existsByBoardIdAndUserId(BOARD_ID, USER_ID)).thenReturn(false);

        assertThat(authorizationService.canAccessList(LIST_ID)).isFalse();
    }

    @Test
    void canAccessList_WithUnknownList_ShouldThrowResourceNotFoundException() {
        when(listRepository.findBoardIdByListId(LIST_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authorizationService.canAccessList(LIST_ID))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("List");
    }

    @Test
    void canModifyList_AsEditor_ShouldReturnTrue() {
        authenticate(regularUser);
        when(listRepository.findBoardIdByListId(LIST_ID)).thenReturn(Optional.of(BOARD_ID));
        when(boardMemberRepository.findRoleByBoardIdAndUserId(BOARD_ID, USER_ID))
                .thenReturn(Optional.of(BoardMemberRole.EDITOR));

        assertThat(authorizationService.canModifyList(LIST_ID)).isTrue();
    }

    @Test
    void canModifyList_AsPlainMember_ShouldReturnFalse() {
        authenticate(regularUser);
        when(listRepository.findBoardIdByListId(LIST_ID)).thenReturn(Optional.of(BOARD_ID));
        when(boardMemberRepository.findRoleByBoardIdAndUserId(BOARD_ID, USER_ID))
                .thenReturn(Optional.of(BoardMemberRole.MEMBER));

        assertThat(authorizationService.canModifyList(LIST_ID)).isFalse();
    }

    @Test
    void canModifyList_WithUnknownList_ShouldThrowResourceNotFoundException() {
        when(listRepository.findBoardIdByListId(LIST_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authorizationService.canModifyList(LIST_ID))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("List");
    }

    // --- canAccessCard / canModifyCard ---

    @Test
    void canAccessCard_AsBoardMember_ShouldReturnTrue() {
        authenticate(regularUser);
        when(cardRepository.findBoardIdByCardId(CARD_ID)).thenReturn(Optional.of(BOARD_ID));
        when(boardMemberRepository.existsByBoardIdAndUserId(BOARD_ID, USER_ID)).thenReturn(true);

        assertThat(authorizationService.canAccessCard(CARD_ID)).isTrue();
    }

    @Test
    void canAccessCard_AsNonMemberOfTheOwningBoard_ShouldReturnFalse() {
        authenticate(regularUser);
        when(cardRepository.findBoardIdByCardId(CARD_ID)).thenReturn(Optional.of(BOARD_ID));
        when(boardMemberRepository.existsByBoardIdAndUserId(BOARD_ID, USER_ID)).thenReturn(false);

        assertThat(authorizationService.canAccessCard(CARD_ID)).isFalse();
    }

    @Test
    void canAccessCard_WithUnknownCard_ShouldThrowResourceNotFoundException() {
        when(cardRepository.findBoardIdByCardId(CARD_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authorizationService.canAccessCard(CARD_ID))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Card");
    }

    @Test
    void canModifyCard_AsEditor_ShouldReturnTrue() {
        authenticate(regularUser);
        when(cardRepository.findBoardIdByCardId(CARD_ID)).thenReturn(Optional.of(BOARD_ID));
        when(boardMemberRepository.findRoleByBoardIdAndUserId(BOARD_ID, USER_ID))
                .thenReturn(Optional.of(BoardMemberRole.EDITOR));

        assertThat(authorizationService.canModifyCard(CARD_ID)).isTrue();
    }

    @Test
    void canModifyCard_AsPlainMember_ShouldReturnFalse() {
        authenticate(regularUser);
        when(cardRepository.findBoardIdByCardId(CARD_ID)).thenReturn(Optional.of(BOARD_ID));
        when(boardMemberRepository.findRoleByBoardIdAndUserId(BOARD_ID, USER_ID))
                .thenReturn(Optional.of(BoardMemberRole.MEMBER));

        assertThat(authorizationService.canModifyCard(CARD_ID)).isFalse();
    }

    @Test
    void canModifyCard_WithUnknownCard_ShouldThrowResourceNotFoundException() {
        when(cardRepository.findBoardIdByCardId(CARD_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authorizationService.canModifyCard(CARD_ID))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Card");
    }

    // --- canModifyLabel ---

    @Test
    void canModifyLabel_AsEditor_ShouldReturnTrue() {
        authenticate(regularUser);
        when(labelRepository.findBoardIdByLabelId(LABEL_ID)).thenReturn(Optional.of(BOARD_ID));
        when(boardMemberRepository.findRoleByBoardIdAndUserId(BOARD_ID, USER_ID))
                .thenReturn(Optional.of(BoardMemberRole.EDITOR));

        assertThat(authorizationService.canModifyLabel(LABEL_ID)).isTrue();
    }

    @Test
    void canModifyLabel_AsPlainMember_ShouldReturnFalse() {
        authenticate(regularUser);
        when(labelRepository.findBoardIdByLabelId(LABEL_ID)).thenReturn(Optional.of(BOARD_ID));
        when(boardMemberRepository.findRoleByBoardIdAndUserId(BOARD_ID, USER_ID))
                .thenReturn(Optional.of(BoardMemberRole.MEMBER));

        assertThat(authorizationService.canModifyLabel(LABEL_ID)).isFalse();
    }

    @Test
    void canModifyLabel_AsNonMember_ShouldReturnFalse() {
        authenticate(regularUser);
        when(labelRepository.findBoardIdByLabelId(LABEL_ID)).thenReturn(Optional.of(BOARD_ID));
        when(boardMemberRepository.findRoleByBoardIdAndUserId(BOARD_ID, USER_ID))
                .thenReturn(Optional.empty());

        assertThat(authorizationService.canModifyLabel(LABEL_ID)).isFalse();
    }

    @Test
    void canModifyLabel_WithUnknownLabel_ShouldThrowResourceNotFoundException() {
        when(labelRepository.findBoardIdByLabelId(LABEL_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authorizationService.canModifyLabel(LABEL_ID))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Label");
    }

    // --- isCommentAuthor ---

    @Test
    void isCommentAuthor_WhenCurrentUserWroteIt_ShouldReturnTrue() {
        authenticate(regularUser);
        when(commentRepository.isAuthoredBy(COMMENT_ID, USER_ID)).thenReturn(Optional.of(true));

        assertThat(authorizationService.isCommentAuthor(COMMENT_ID)).isTrue();
    }

    @Test
    void isCommentAuthor_WhenSomeoneElseWroteIt_ShouldReturnFalse() {
        authenticate(regularUser);
        when(commentRepository.isAuthoredBy(COMMENT_ID, USER_ID)).thenReturn(Optional.of(false));

        assertThat(authorizationService.isCommentAuthor(COMMENT_ID)).isFalse();
    }

    /**
     * An admin may delete a comment but not rewrite someone's words, so this check has no admin
     * bypass — the authority is irrelevant here and only authorship is asked about.
     */
    @Test
    void isCommentAuthor_AsAdminOnAnotherUsersComment_ShouldReturnFalse() {
        authenticate(adminUser);
        when(commentRepository.isAuthoredBy(COMMENT_ID, ADMIN_ID)).thenReturn(Optional.of(false));

        assertThat(authorizationService.isCommentAuthor(COMMENT_ID)).isFalse();
    }

    @Test
    void isCommentAuthor_WithUnknownComment_ShouldThrowResourceNotFoundException() {
        authenticate(regularUser);
        when(commentRepository.isAuthoredBy(COMMENT_ID, USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authorizationService.isCommentAuthor(COMMENT_ID))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Comment");
    }

    @Test
    void isCommentAuthor_WhenUnauthenticated_ShouldThrowAccessDeniedException() {
        assertThatThrownBy(() -> authorizationService.isCommentAuthor(COMMENT_ID))
                .isInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(commentRepository);
    }

    // --- canModifyComment ---

    @Test
    void canModifyComment_AsAdmin_ShouldReturnTrueWithoutLookingUpTheComment() {
        authenticate(adminUser);

        assertThat(authorizationService.canModifyComment(COMMENT_ID)).isTrue();

        // The admin branch is evaluated first, so a deletion by an admin never depends on the
        // comment still existing — and never raises the 404 that isCommentAuthor would.
        verifyNoInteractions(commentRepository);
    }

    @Test
    void canModifyComment_AsAuthor_ShouldReturnTrue() {
        authenticate(regularUser);
        when(commentRepository.isAuthoredBy(COMMENT_ID, USER_ID)).thenReturn(Optional.of(true));

        assertThat(authorizationService.canModifyComment(COMMENT_ID)).isTrue();
    }

    @Test
    void canModifyComment_AsAnotherNonAdminUser_ShouldReturnFalse() {
        authenticate(regularUser);
        when(commentRepository.isAuthoredBy(COMMENT_ID, USER_ID)).thenReturn(Optional.of(false));

        assertThat(authorizationService.canModifyComment(COMMENT_ID)).isFalse();
    }

    @Test
    void canModifyComment_AsModerator_ShouldFallBackToAuthorship() {
        authenticate(moderatorUser);
        when(commentRepository.isAuthoredBy(COMMENT_ID, MODERATOR_ID)).thenReturn(Optional.of(false));

        // Only ROLE_ADMIN bypasses here; a moderator is treated as an ordinary user for comments.
        assertThat(authorizationService.canModifyComment(COMMENT_ID)).isFalse();
    }

    // --- isAdmin / isAdminOrModerator ---

    @Test
    void isAdmin_WithAdminAuthority_ShouldReturnTrue() {
        authenticate(adminUser);

        assertThat(authorizationService.isAdmin()).isTrue();
    }

    @Test
    void isAdmin_WithModeratorAuthority_ShouldReturnFalse() {
        authenticate(moderatorUser);

        assertThat(authorizationService.isAdmin()).isFalse();
    }

    @Test
    void isAdmin_WhenUnauthenticated_ShouldReturnFalse() {
        assertThat(authorizationService.isAdmin()).isFalse();
    }

    @Test
    void isAdminOrModerator_WithModeratorAuthority_ShouldReturnTrue() {
        authenticate(moderatorUser);

        assertThat(authorizationService.isAdminOrModerator()).isTrue();
    }

    @Test
    void isAdminOrModerator_WithPlainUserAuthority_ShouldReturnFalse() {
        authenticate(regularUser);

        assertThat(authorizationService.isAdminOrModerator()).isFalse();
    }

    // --- getCurrentUser ---

    @Test
    void getCurrentUser_WithUserPrincipalInContext_ShouldReturnIt() {
        authenticate(regularUser);

        assertThat(authorizationService.getCurrentUser()).isSameAs(regularUser);
    }

    @Test
    void getCurrentUser_WhenUnauthenticated_ShouldThrowAccessDeniedException() {
        assertThatThrownBy(() -> authorizationService.getCurrentUser())
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("not authenticated");
    }

    @Test
    void getCurrentUser_WithNonUserPrincipal_ShouldThrowAccessDeniedException() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("anonymousUser", null, List.of()));

        assertThatThrownBy(() -> authorizationService.getCurrentUser())
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("Invalid authentication principal");
    }

    // --- canAccessBoard(boardId, principal) — the WebSocket overload ---

    @Test
    void canAccessBoardWithPrincipal_AsBoardMember_ShouldReturnTrue() {
        when(boardMemberRepository.existsByBoardIdAndUserId(BOARD_ID, USER_ID)).thenReturn(true);

        // No authentication is placed in the context: the overload exists precisely because STOMP
        // frames are handled on a thread where SecurityContextHolder is empty.
        assertThat(authorizationService.canAccessBoard(BOARD_ID, regularUser)).isTrue();
    }

    @Test
    void canAccessBoardWithPrincipal_AsNonMember_ShouldReturnFalse() {
        when(boardMemberRepository.existsByBoardIdAndUserId(BOARD_ID, USER_ID)).thenReturn(false);

        assertThat(authorizationService.canAccessBoard(BOARD_ID, regularUser)).isFalse();
    }

    @Test
    void canAccessBoardWithPrincipal_AsAdmin_ShouldReturnTrueWithoutMembershipLookup() {
        assertThat(authorizationService.canAccessBoard(BOARD_ID, adminUser)).isTrue();

        verify(boardMemberRepository, never()).existsByBoardIdAndUserId(anyLong(), anyLong());
    }

    @Test
    void canAccessBoardWithPrincipal_AsModerator_ShouldReturnTrue() {
        assertThat(authorizationService.canAccessBoard(BOARD_ID, moderatorUser)).isTrue();
    }

    // --- canAccessCard(cardId, principal) — the WebSocket overload ---

    @Test
    void canAccessCardWithPrincipal_AsBoardMember_ShouldReturnTrue() {
        when(cardRepository.findBoardIdByCardId(CARD_ID)).thenReturn(Optional.of(BOARD_ID));
        when(boardMemberRepository.existsByBoardIdAndUserId(BOARD_ID, USER_ID)).thenReturn(true);

        assertThat(authorizationService.canAccessCard(CARD_ID, regularUser)).isTrue();
    }

    @Test
    void canAccessCardWithPrincipal_AsNonMember_ShouldReturnFalse() {
        when(cardRepository.findBoardIdByCardId(CARD_ID)).thenReturn(Optional.of(BOARD_ID));
        when(boardMemberRepository.existsByBoardIdAndUserId(BOARD_ID, USER_ID)).thenReturn(false);

        assertThat(authorizationService.canAccessCard(CARD_ID, regularUser)).isFalse();
    }

    /**
     * Unlike the SpEL-facing {@code canAccessCard(Long)}, the subscription overload answers
     * {@code false} for a card that no longer exists instead of throwing, so a stale client
     * subscription is refused rather than turned into an error frame.
     */
    @Test
    void canAccessCardWithPrincipal_WithUnknownCard_ShouldReturnFalseRatherThanThrow() {
        when(cardRepository.findBoardIdByCardId(CARD_ID)).thenReturn(Optional.empty());

        assertThat(authorizationService.canAccessCard(CARD_ID, regularUser)).isFalse();

        verifyNoInteractions(boardMemberRepository);
    }

    @Test
    void canAccessCardWithPrincipal_AsAdmin_ShouldStillRequireTheCardToExist() {
        when(cardRepository.findBoardIdByCardId(CARD_ID)).thenReturn(Optional.empty());

        assertThat(authorizationService.canAccessCard(CARD_ID, adminUser)).isFalse();
    }

    // --- helpers ---

    private static UserPrincipal principal(Long id, String username, String... roles) {
        List<GrantedAuthority> authorities = Arrays.stream(roles)
                .map(role -> (GrantedAuthority) new SimpleGrantedAuthority(role))
                .toList();
        return new UserPrincipal(id, username, username + "@example.com", null, true, authorities);
    }

    private static void authenticate(UserPrincipal principal) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }
}
