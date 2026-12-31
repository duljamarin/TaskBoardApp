package com.taskboard.service;

import com.taskboard.exception.ResourceNotFoundException;
import com.taskboard.model.dto.request.CreateCommentRequest;
import com.taskboard.model.dto.response.CommentDTO;
import com.taskboard.model.entity.ActivityType;
import com.taskboard.model.entity.Board;
import com.taskboard.model.entity.BoardList;
import com.taskboard.model.entity.Card;
import com.taskboard.model.entity.Comment;
import com.taskboard.model.entity.Priority;
import com.taskboard.model.entity.User;
import com.taskboard.repository.CardRepository;
import com.taskboard.repository.CommentRepository;
import com.taskboard.repository.UserRepository;
import com.taskboard.service.event.CommentAddedAppEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CommentServiceTest {

    @Mock
    private CommentRepository commentRepository;

    @Mock
    private CardRepository cardRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private ActivityLogService activityLogService;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @InjectMocks
    private CommentService commentService;

    @Captor
    private ArgumentCaptor<CommentAddedAppEvent> eventCaptor;

    private Board testBoard;
    private Card testCard;
    private User author;
    private Comment testComment;

    @BeforeEach
    void setUp() {
        author = User.builder()
                .id(1L)
                .username("testuser")
                .email("test@example.com")
                .fullName("Test User")
                .active(true)
                .build();

        testBoard = Board.builder()
                .id(10L)
                .name("Test Board")
                .owner(author)
                .archived(false)
                .build();

        BoardList list = BoardList.builder()
                .id(100L)
                .name("To Do")
                .board(testBoard)
                .position(0)
                .build();

        testCard = Card.builder()
                .id(1000L)
                .title("Test Card")
                .list(list)
                .position(0)
                .priority(Priority.MEDIUM)
                .build();

        testComment = Comment.builder()
                .id(5000L)
                .card(testCard)
                .author(author)
                .content("Looks good to me")
                .edited(false)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
    }

    // --- getCommentsByCardId ---

    @Test
    void getCommentsByCardId_WithValidCard_ShouldReturnThread() {
        when(cardRepository.existsById(1000L)).thenReturn(true);
        when(commentRepository.findByCardIdWithAuthor(1000L)).thenReturn(List.of(testComment));

        List<CommentDTO> result = commentService.getCommentsByCardId(1000L);

        assertThat(result).singleElement().satisfies(dto -> {
            assertThat(dto.id()).isEqualTo(5000L);
            assertThat(dto.cardId()).isEqualTo(1000L);
            assertThat(dto.authorId()).isEqualTo(1L);
            assertThat(dto.authorUsername()).isEqualTo("testuser");
            assertThat(dto.content()).isEqualTo("Looks good to me");
            assertThat(dto.edited()).isFalse();
        });
    }

    /**
     * The author association is nullable so a comment survives the deletion of its writer; the DTO
     * has to tolerate that rather than dereference it.
     */
    @Test
    void getCommentsByCardId_WithDeletedAuthor_ShouldReturnNullAuthorFields() {
        testComment.setAuthor(null);
        when(cardRepository.existsById(1000L)).thenReturn(true);
        when(commentRepository.findByCardIdWithAuthor(1000L)).thenReturn(List.of(testComment));

        CommentDTO result = commentService.getCommentsByCardId(1000L).getFirst();

        assertThat(result.authorId()).isNull();
        assertThat(result.authorUsername()).isNull();
        assertThat(result.content()).isEqualTo("Looks good to me");
    }

    @Test
    void getCommentsByCardId_WithUnknownCard_ShouldThrowResourceNotFoundException() {
        when(cardRepository.existsById(999L)).thenReturn(false);

        assertThatThrownBy(() -> commentService.getCommentsByCardId(999L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Card");

        verify(commentRepository, never()).findByCardIdWithAuthor(anyLong());
    }

    @Test
    void getCommentsByCardId_WithNoComments_ShouldReturnEmptyList() {
        when(cardRepository.existsById(1000L)).thenReturn(true);
        when(commentRepository.findByCardIdWithAuthor(1000L)).thenReturn(List.of());

        assertThat(commentService.getCommentsByCardId(1000L)).isEmpty();
    }

    // --- addComment ---

    @Test
    void addComment_WithValidRequest_ShouldPersistAndReturnDTO() {
        when(cardRepository.findByIdWithDetails(1000L)).thenReturn(Optional.of(testCard));
        when(userRepository.findById(1L)).thenReturn(Optional.of(author));
        when(commentRepository.save(any(Comment.class))).thenAnswer(this::savedWithId);

        CommentDTO result = commentService.addComment(1000L, new CreateCommentRequest("Nice work"), 1L);

        assertThat(result.id()).isEqualTo(5001L);
        assertThat(result.cardId()).isEqualTo(1000L);
        assertThat(result.authorUsername()).isEqualTo("testuser");
        assertThat(result.content()).isEqualTo("Nice work");
        assertThat(result.edited()).isFalse();
    }

    @Test
    void addComment_ShouldRecordCommentAddedActivity() {
        when(cardRepository.findByIdWithDetails(1000L)).thenReturn(Optional.of(testCard));
        when(userRepository.findById(1L)).thenReturn(Optional.of(author));
        when(commentRepository.save(any(Comment.class))).thenAnswer(this::savedWithId);

        commentService.addComment(1000L, new CreateCommentRequest("Nice work"), 1L);

        verify(activityLogService).record(argThat(record ->
                record.type() == ActivityType.COMMENT_ADDED
                        && record.board() == testBoard
                        && record.userId() == 1L
                        && "testuser".equals(record.details().get("author"))));
    }

    @Test
    void addComment_ShouldPublishCommentAddedEventWithBoardContext() {
        when(cardRepository.findByIdWithDetails(1000L)).thenReturn(Optional.of(testCard));
        when(userRepository.findById(1L)).thenReturn(Optional.of(author));
        when(commentRepository.save(any(Comment.class))).thenAnswer(this::savedWithId);

        CommentDTO result = commentService.addComment(1000L, new CreateCommentRequest("Nice work"), 1L);

        verify(eventPublisher).publishEvent(eventCaptor.capture());
        CommentAddedAppEvent event = eventCaptor.getValue();
        assertThat(event.commentId()).isEqualTo(5001L);
        assertThat(event.cardId()).isEqualTo(1000L);
        assertThat(event.cardTitle()).isEqualTo("Test Card");
        assertThat(event.boardId()).isEqualTo(10L);
        assertThat(event.boardName()).isEqualTo("Test Board");
        assertThat(event.authorId()).isEqualTo(1L);
        assertThat(event.authorUsername()).isEqualTo("testuser");
        assertThat(event.contentPreview()).isEqualTo("Nice work");
        // The same DTO instance is returned to the caller and carried on the event.
        assertThat(event.commentDTO()).isSameAs(result);
    }

    @Test
    void addComment_WithLongContent_ShouldTruncateTheNotificationPreview() {
        String content = "x".repeat(150);
        when(cardRepository.findByIdWithDetails(1000L)).thenReturn(Optional.of(testCard));
        when(userRepository.findById(1L)).thenReturn(Optional.of(author));
        when(commentRepository.save(any(Comment.class))).thenAnswer(this::savedWithId);

        CommentDTO result = commentService.addComment(1000L, new CreateCommentRequest(content), 1L);

        verify(eventPublisher).publishEvent(eventCaptor.capture());
        assertThat(eventCaptor.getValue().contentPreview()).isEqualTo("x".repeat(100) + "...");
        // Only the preview is shortened; the stored comment keeps the full text.
        assertThat(result.content()).hasSize(150);
    }

    @Test
    void addComment_WithContentExactlyAtThePreviewLimit_ShouldNotTruncate() {
        String content = "x".repeat(100);
        when(cardRepository.findByIdWithDetails(1000L)).thenReturn(Optional.of(testCard));
        when(userRepository.findById(1L)).thenReturn(Optional.of(author));
        when(commentRepository.save(any(Comment.class))).thenAnswer(this::savedWithId);

        commentService.addComment(1000L, new CreateCommentRequest(content), 1L);

        verify(eventPublisher).publishEvent(eventCaptor.capture());
        assertThat(eventCaptor.getValue().contentPreview()).isEqualTo(content);
    }

    @Test
    void addComment_WithUnknownCard_ShouldThrowResourceNotFoundException() {
        when(cardRepository.findByIdWithDetails(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() ->
                commentService.addComment(999L, new CreateCommentRequest("Nice work"), 1L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Card");

        verify(commentRepository, never()).save(any());
        verify(eventPublisher, never()).publishEvent(any(CommentAddedAppEvent.class));
    }

    @Test
    void addComment_WithUnknownAuthor_ShouldThrowResourceNotFoundException() {
        when(cardRepository.findByIdWithDetails(1000L)).thenReturn(Optional.of(testCard));
        when(userRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() ->
                commentService.addComment(1000L, new CreateCommentRequest("Nice work"), 99L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("User");

        verify(commentRepository, never()).save(any());
    }

    // --- updateComment ---

    @Test
    void updateComment_ShouldReplaceContentAndFlagAsEdited() {
        when(commentRepository.findById(5000L)).thenReturn(Optional.of(testComment));
        when(commentRepository.save(testComment)).thenReturn(testComment);

        CommentDTO result = commentService.updateComment(5000L, new CreateCommentRequest("Reworded"));

        assertThat(result.content()).isEqualTo("Reworded");
        assertThat(result.edited()).isTrue();
        assertThat(testComment.isEdited()).isTrue();
    }

    /**
     * The DTO's {@code cardId} is what the {@code @CacheEvict} key is derived from, so the comment
     * thread it belongs to has to come back on the result rather than be looked up again.
     */
    @Test
    void updateComment_ShouldReturnTheCardIdTheCacheKeyIsDerivedFrom() {
        when(commentRepository.findById(5000L)).thenReturn(Optional.of(testComment));
        when(commentRepository.save(testComment)).thenReturn(testComment);

        CommentDTO result = commentService.updateComment(5000L, new CreateCommentRequest("Reworded"));

        assertThat(result.cardId()).isEqualTo(1000L);
    }

    /**
     * Author-only editing is enforced by {@code @authorizationService.isCommentAuthor} on the
     * endpoint, not here: this method takes no acting user at all, so the service rewrites any
     * comment it is handed. Pinned so moving the rule out of the annotation does not go unnoticed.
     */
    @Test
    void updateComment_ShouldNotEnforceAuthorshipItself() {
        when(commentRepository.findById(5000L)).thenReturn(Optional.of(testComment));
        when(commentRepository.save(testComment)).thenReturn(testComment);

        commentService.updateComment(5000L, new CreateCommentRequest("Reworded by anyone"));

        assertThat(testComment.getContent()).isEqualTo("Reworded by anyone");
        verify(commentRepository, never()).isAuthoredBy(anyLong(), anyLong());
    }

    @Test
    void updateComment_WithInvalidId_ShouldThrowResourceNotFoundException() {
        when(commentRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> commentService.updateComment(99L, new CreateCommentRequest("Reworded")))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Comment");

        verify(commentRepository, never()).save(any());
    }

    // --- deleteComment ---

    @Test
    void deleteComment_ShouldDeleteAndReturnCardId() {
        when(commentRepository.findById(5000L)).thenReturn(Optional.of(testComment));

        Long cardId = commentService.deleteComment(5000L);

        // The returned card id is what the @CacheEvict key is derived from.
        assertThat(cardId).isEqualTo(1000L);
        verify(commentRepository).delete(testComment);
    }

    /**
     * Author-or-admin is enforced by {@code @authorizationService.canModifyComment} on the
     * endpoint; the service deliberately takes no acting user or admin flag.
     */
    @Test
    void deleteComment_ShouldNotEnforcePermissionsItself() {
        when(commentRepository.findById(5000L)).thenReturn(Optional.of(testComment));

        commentService.deleteComment(5000L);

        verify(commentRepository, never()).isAuthoredBy(anyLong(), anyLong());
    }

    @Test
    void deleteComment_WithInvalidId_ShouldThrowResourceNotFoundException() {
        when(commentRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> commentService.deleteComment(99L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Comment");

        verify(commentRepository, never()).delete(any(Comment.class));
    }

    /** Mirrors JPA's IDENTITY generation, which stamps the id onto the instance it was handed. */
    private Comment savedWithId(org.mockito.invocation.InvocationOnMock invocation) {
        Comment comment = invocation.getArgument(0);
        comment.setId(5001L);
        return comment;
    }
}
