package com.taskboard.service;

import com.taskboard.exception.ResourceNotFoundException;
import com.taskboard.model.dto.request.CreateLabelRequest;
import com.taskboard.model.dto.response.LabelDTO;
import com.taskboard.model.entity.Board;
import com.taskboard.model.entity.BoardList;
import com.taskboard.model.entity.Card;
import com.taskboard.model.entity.Label;
import com.taskboard.model.entity.Priority;
import com.taskboard.model.entity.User;
import com.taskboard.repository.BoardRepository;
import com.taskboard.repository.CardRepository;
import com.taskboard.repository.LabelRepository;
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
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LabelServiceTest {

    @Mock
    private LabelRepository labelRepository;

    @Mock
    private BoardRepository boardRepository;

    @Mock
    private CardRepository cardRepository;

    @InjectMocks
    private LabelService labelService;

    private Board testBoard;
    private Board otherBoard;
    private Label testLabel;
    private Card testCard;

    @BeforeEach
    void setUp() {
        User owner = User.builder()
                .id(1L)
                .username("testuser")
                .email("test@example.com")
                .fullName("Test User")
                .active(true)
                .build();

        testBoard = Board.builder()
                .id(10L)
                .name("Test Board")
                .owner(owner)
                .archived(false)
                .build();

        otherBoard = Board.builder()
                .id(20L)
                .name("Other Board")
                .owner(owner)
                .archived(false)
                .build();

        testLabel = Label.builder()
                .id(50L)
                .name("bug")
                .color("#e74c3c")
                .board(testBoard)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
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
    }

    // --- getLabelsByBoardId ---

    @Test
    void getLabelsByBoardId_WithValidBoard_ShouldReturnLabels() {
        when(boardRepository.existsById(10L)).thenReturn(true);
        when(labelRepository.findByBoardIdOrderByNameAsc(10L)).thenReturn(List.of(testLabel));

        List<LabelDTO> result = labelService.getLabelsByBoardId(10L);

        assertThat(result).singleElement().satisfies(dto -> {
            assertThat(dto.name()).isEqualTo("bug");
            assertThat(dto.color()).isEqualTo("#e74c3c");
            assertThat(dto.boardId()).isEqualTo(10L);
        });
    }

    @Test
    void getLabelsByBoardId_WithUnknownBoard_ShouldThrowResourceNotFoundException() {
        when(boardRepository.existsById(99L)).thenReturn(false);

        assertThatThrownBy(() -> labelService.getLabelsByBoardId(99L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Board");

        verify(labelRepository, never()).findByBoardIdOrderByNameAsc(anyLong());
    }

    // --- createLabel ---

    @Test
    void createLabel_WithValidRequest_ShouldCreateLabel() {
        CreateLabelRequest request = CreateLabelRequest.builder()
                .name("feature")
                .color("#2ecc71")
                .build();

        when(boardRepository.findByIdAndArchivedFalse(10L)).thenReturn(Optional.of(testBoard));
        when(labelRepository.existsByBoardIdAndName(10L, "feature")).thenReturn(false);
        when(labelRepository.save(any(Label.class))).thenAnswer(invocation -> invocation.getArgument(0));

        LabelDTO result = labelService.createLabel(10L, request);

        assertThat(result.name()).isEqualTo("feature");
        assertThat(result.color()).isEqualTo("#2ecc71");
        assertThat(result.boardId()).isEqualTo(10L);
    }

    @Test
    void createLabel_WithoutColor_ShouldFallBackToTheDefaultColor() {
        CreateLabelRequest request = CreateLabelRequest.builder()
                .name("feature")
                .build();

        when(boardRepository.findByIdAndArchivedFalse(10L)).thenReturn(Optional.of(testBoard));
        when(labelRepository.existsByBoardIdAndName(10L, "feature")).thenReturn(false);
        when(labelRepository.save(any(Label.class))).thenAnswer(invocation -> invocation.getArgument(0));

        LabelDTO result = labelService.createLabel(10L, request);

        // The request record already normalises a null colour, so the service's own null check
        // never fires — both paths land on the same default.
        assertThat(result.color()).isEqualTo(CreateLabelRequest.DEFAULT_COLOR);
    }

    /**
     * A duplicate name is a conflict, but the service raises a bare {@link IllegalArgumentException},
     * which {@code GlobalExceptionHandler} does not map — so the client sees HTTP 500 rather than
     * 409. Asserted as it behaves today; see the accompanying report.
     */
    @Test
    void createLabel_WithDuplicateName_ShouldThrowIllegalArgumentException() {
        CreateLabelRequest request = CreateLabelRequest.builder()
                .name("bug")
                .build();

        when(boardRepository.findByIdAndArchivedFalse(10L)).thenReturn(Optional.of(testBoard));
        when(labelRepository.existsByBoardIdAndName(10L, "bug")).thenReturn(true);

        assertThatThrownBy(() -> labelService.createLabel(10L, request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("already exists in this board");

        verify(labelRepository, never()).save(any());
    }

    @Test
    void createLabel_WithArchivedOrMissingBoard_ShouldThrowResourceNotFoundException() {
        CreateLabelRequest request = CreateLabelRequest.builder()
                .name("feature")
                .build();

        when(boardRepository.findByIdAndArchivedFalse(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> labelService.createLabel(99L, request))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Board");

        verify(labelRepository, never()).existsByBoardIdAndName(anyLong(), anyString());
    }

    // --- updateLabel ---

    @Test
    void updateLabel_WithNewName_ShouldRenameAfterUniquenessCheck() {
        CreateLabelRequest request = CreateLabelRequest.builder()
                .name("defect")
                .color("#e74c3c")
                .build();

        when(labelRepository.findByIdWithBoard(50L)).thenReturn(Optional.of(testLabel));
        when(labelRepository.existsByBoardIdAndName(10L, "defect")).thenReturn(false);
        when(labelRepository.save(testLabel)).thenReturn(testLabel);

        LabelDTO result = labelService.updateLabel(50L, request);

        assertThat(result.name()).isEqualTo("defect");
        assertThat(testLabel.getName()).isEqualTo("defect");
    }

    @Test
    void updateLabel_WithUnchangedName_ShouldSkipTheUniquenessCheck() {
        CreateLabelRequest request = CreateLabelRequest.builder()
                .name("bug")
                .color("#2ecc71")
                .build();

        when(labelRepository.findByIdWithBoard(50L)).thenReturn(Optional.of(testLabel));
        when(labelRepository.save(testLabel)).thenReturn(testLabel);

        LabelDTO result = labelService.updateLabel(50L, request);

        assertThat(result.color()).isEqualTo("#2ecc71");
        // Short-circuited: a label keeping its own name must not collide with itself.
        verify(labelRepository, never()).existsByBoardIdAndName(anyLong(), anyString());
    }

    /**
     * Renaming a label must not repaint it. {@code CreateLabelRequest} deliberately leaves a missing
     * colour null so this guard can tell "not supplied" from "set it to this" — it previously
     * defaulted to {@code #3498db} in the canonical constructor, which made the guard always fire
     * and silently overwrote the stored colour on every rename.
     */
    @Test
    void updateLabel_WithoutColor_ShouldKeepTheStoredColor() {
        CreateLabelRequest request = CreateLabelRequest.builder()
                .name("renamed")
                .build();

        when(labelRepository.findByIdWithBoard(50L)).thenReturn(Optional.of(testLabel));
        when(labelRepository.existsByBoardIdAndName(10L, "renamed")).thenReturn(false);
        when(labelRepository.save(testLabel)).thenReturn(testLabel);

        LabelDTO result = labelService.updateLabel(50L, request);

        assertThat(result.name()).isEqualTo("renamed");
        assertThat(result.color()).isEqualTo("#e74c3c");
        assertThat(testLabel.getColor()).isEqualTo("#e74c3c");
    }

    @Test
    void updateLabel_WithDuplicateName_ShouldThrowIllegalArgumentException() {
        CreateLabelRequest request = CreateLabelRequest.builder()
                .name("feature")
                .build();

        when(labelRepository.findByIdWithBoard(50L)).thenReturn(Optional.of(testLabel));
        when(labelRepository.existsByBoardIdAndName(10L, "feature")).thenReturn(true);

        assertThatThrownBy(() -> labelService.updateLabel(50L, request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("already exists in this board");

        verify(labelRepository, never()).save(any());
        assertThat(testLabel.getName()).isEqualTo("bug");
    }

    @Test
    void updateLabel_WithInvalidId_ShouldThrowResourceNotFoundException() {
        CreateLabelRequest request = CreateLabelRequest.builder()
                .name("defect")
                .build();

        when(labelRepository.findByIdWithBoard(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> labelService.updateLabel(99L, request))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Label");
    }

    // --- deleteLabel ---

    @Test
    void deleteLabel_ShouldDeleteAndReturnBoardId() {
        when(labelRepository.findByIdWithBoard(50L)).thenReturn(Optional.of(testLabel));

        Long boardId = labelService.deleteLabel(50L);

        // The returned board id is what the @CacheEvict key is derived from.
        assertThat(boardId).isEqualTo(10L);
        verify(labelRepository).delete(testLabel);
    }

    @Test
    void deleteLabel_WithInvalidId_ShouldThrowResourceNotFoundException() {
        when(labelRepository.findByIdWithBoard(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> labelService.deleteLabel(99L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Label");

        verify(labelRepository, never()).delete(any(Label.class));
    }

    // --- assignLabelToCard ---

    @Test
    void assignLabelToCard_WithSameBoard_ShouldAttachLabelAndReturnBoardId() {
        when(cardRepository.findByIdWithDetails(1000L)).thenReturn(Optional.of(testCard));
        when(labelRepository.findByIdWithBoard(50L)).thenReturn(Optional.of(testLabel));

        Long boardId = labelService.assignLabelToCard(1000L, 50L);

        assertThat(boardId).isEqualTo(10L);
        assertThat(testCard.getLabels()).containsExactly(testLabel);
        verify(cardRepository).save(testCard);
    }

    /**
     * Cross-board assignment is rejected, but with a bare {@link IllegalArgumentException} that
     * {@code GlobalExceptionHandler} does not map — HTTP 500 instead of 400/409. Asserted as it
     * behaves today; see the accompanying report.
     */
    @Test
    void assignLabelToCard_WithLabelFromAnotherBoard_ShouldThrowIllegalArgumentException() {
        testLabel.setBoard(otherBoard);
        when(cardRepository.findByIdWithDetails(1000L)).thenReturn(Optional.of(testCard));
        when(labelRepository.findByIdWithBoard(50L)).thenReturn(Optional.of(testLabel));

        assertThatThrownBy(() -> labelService.assignLabelToCard(1000L, 50L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must belong to the same board");

        assertThat(testCard.getLabels()).isEmpty();
        verify(cardRepository, never()).save(any());
    }

    @Test
    void assignLabelToCard_WithUnknownCard_ShouldThrowResourceNotFoundException() {
        when(cardRepository.findByIdWithDetails(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> labelService.assignLabelToCard(999L, 50L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Card");

        verify(labelRepository, never()).findByIdWithBoard(anyLong());
    }

    @Test
    void assignLabelToCard_WithUnknownLabel_ShouldThrowResourceNotFoundException() {
        when(cardRepository.findByIdWithDetails(1000L)).thenReturn(Optional.of(testCard));
        when(labelRepository.findByIdWithBoard(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> labelService.assignLabelToCard(1000L, 99L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Label");

        verify(cardRepository, never()).save(any());
    }

    // --- removeLabelFromCard ---

    @Test
    void removeLabelFromCard_ShouldDetachLabelAndReturnBoardId() {
        testCard.getLabels().add(testLabel);
        when(cardRepository.findByIdWithDetails(1000L)).thenReturn(Optional.of(testCard));
        when(labelRepository.findById(50L)).thenReturn(Optional.of(testLabel));

        Long boardId = labelService.removeLabelFromCard(1000L, 50L);

        assertThat(boardId).isEqualTo(10L);
        assertThat(testCard.getLabels()).isEmpty();
        verify(cardRepository).save(testCard);
    }

    @Test
    void removeLabelFromCard_WhenLabelNotAttached_ShouldStillSucceed() {
        when(cardRepository.findByIdWithDetails(1000L)).thenReturn(Optional.of(testCard));
        when(labelRepository.findById(50L)).thenReturn(Optional.of(testLabel));

        // Removal is idempotent: Set.remove on an absent element is a no-op, not an error.
        assertThat(labelService.removeLabelFromCard(1000L, 50L)).isEqualTo(10L);
        assertThat(testCard.getLabels()).isEmpty();
    }

    @Test
    void removeLabelFromCard_WithUnknownCard_ShouldThrowResourceNotFoundException() {
        when(cardRepository.findByIdWithDetails(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> labelService.removeLabelFromCard(999L, 50L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Card");
    }

    @Test
    void removeLabelFromCard_WithUnknownLabel_ShouldThrowResourceNotFoundException() {
        when(cardRepository.findByIdWithDetails(1000L)).thenReturn(Optional.of(testCard));
        when(labelRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> labelService.removeLabelFromCard(1000L, 99L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Label");

        verify(cardRepository, never()).save(any());
    }

    // --- getLabelsForCard ---

    @Test
    void getLabelsForCard_ShouldReturnTheCardsLabels() {
        testCard.getLabels().add(testLabel);
        when(cardRepository.findByIdWithDetails(1000L)).thenReturn(Optional.of(testCard));

        List<LabelDTO> result = labelService.getLabelsForCard(1000L);

        assertThat(result).singleElement().satisfies(dto -> {
            assertThat(dto.id()).isEqualTo(50L);
            assertThat(dto.name()).isEqualTo("bug");
        });
    }

    @Test
    void getLabelsForCard_WithNoLabels_ShouldReturnEmptyList() {
        when(cardRepository.findByIdWithDetails(1000L)).thenReturn(Optional.of(testCard));

        assertThat(labelService.getLabelsForCard(1000L)).isEmpty();
    }

    @Test
    void getLabelsForCard_WithUnknownCard_ShouldThrowResourceNotFoundException() {
        when(cardRepository.findByIdWithDetails(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> labelService.getLabelsForCard(999L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Card");
    }
}
