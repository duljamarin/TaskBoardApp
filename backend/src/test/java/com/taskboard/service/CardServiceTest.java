package com.taskboard.service;

import com.taskboard.exception.ResourceNotFoundException;
import com.taskboard.model.dto.request.CreateCardRequest;
import com.taskboard.model.dto.request.UpdateCardRequest;
import com.taskboard.model.dto.response.CardDTO;
import com.taskboard.model.entity.ActivityType;
import com.taskboard.model.entity.Board;
import com.taskboard.model.entity.BoardList;
import com.taskboard.model.entity.BoardMember;
import com.taskboard.model.entity.BoardMemberRole;
import com.taskboard.model.entity.Card;
import com.taskboard.model.entity.Priority;
import com.taskboard.model.entity.User;
import com.taskboard.repository.BoardMemberRepository;
import com.taskboard.repository.CardRepository;
import com.taskboard.repository.ListRepository;
import com.taskboard.repository.UserRepository;
import com.taskboard.service.event.CardCreatedAppEvent;
import com.taskboard.service.event.CardDeletedAppEvent;
import com.taskboard.service.event.CardUpdatedAppEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CardServiceTest {

    private static final Long CARD_ID = 1000L;
    private static final Long LIST_ID = 10L;
    private static final Long BOARD_ID = 100L;
    private static final Long CREATOR_ID = 1L;
    private static final Long ASSIGNEE_ID = 2L;
    private static final Long ACTING_USER_ID = 7L;

    @Mock
    private CardRepository cardRepository;

    @Mock
    private ListRepository listRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private BoardMemberRepository boardMemberRepository;

    @Mock
    private ActivityLogService activityLogService;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @InjectMocks
    private CardService cardService;

    private User creator;
    private User assignee;
    private Board testBoard;
    private BoardList testList;
    private Card testCard;

    @BeforeEach
    void setUp() {
        creator = User.builder()
                .id(CREATOR_ID)
                .username("testuser")
                .email("test@example.com")
                .fullName("Test User")
                .active(true)
                .build();

        assignee = User.builder()
                .id(ASSIGNEE_ID)
                .username("assignee")
                .email("assignee@example.com")
                .fullName("Assignee User")
                .active(true)
                .build();

        testBoard = Board.builder()
                .id(BOARD_ID)
                .name("Test Board")
                .owner(creator)
                .archived(false)
                .build();

        testList = BoardList.builder()
                .id(LIST_ID)
                .name("To Do")
                .board(testBoard)
                .position(0)
                .build();

        testCard = Card.builder()
                .id(CARD_ID)
                .title("Test Card")
                .description("Test Description")
                .list(testList)
                .position(2)
                .priority(Priority.MEDIUM)
                .build();
    }

    // --- getCardsByListId ---

    @Test
    void getCardsByListId_ShouldReturnCardsOfTheList() {
        when(cardRepository.findByListIdWithDetails(LIST_ID)).thenReturn(List.of(testCard));

        List<CardDTO> result = cardService.getCardsByListId(LIST_ID);

        assertThat(result).hasSize(1);
        assertThat(result.getFirst().title()).isEqualTo("Test Card");
        assertThat(result.getFirst().listName()).isEqualTo("To Do");
    }

    /**
     * The list read goes through the {@code WithDetails} query, which fetches list and board, so
     * {@code CardDTO.from} can fill {@code boardId} without a further select per card.
     */
    @Test
    void getCardsByListId_ShouldReturnDtosCarryingTheBoardId() {
        when(cardRepository.findByListIdWithDetails(LIST_ID)).thenReturn(List.of(testCard));

        assertThat(cardService.getCardsByListId(LIST_ID))
                .singleElement()
                .satisfies(card -> assertThat(card.boardId()).isEqualTo(BOARD_ID));
    }

    @Test
    void getCardsByListId_WhenListHasNoCards_ShouldReturnEmptyList() {
        when(cardRepository.findByListIdWithDetails(LIST_ID)).thenReturn(List.of());

        assertThat(cardService.getCardsByListId(LIST_ID)).isEmpty();
    }

    // --- getCardById ---

    @Test
    void getCardById_WithValidId_ShouldReturnCard() {
        when(cardRepository.findByIdWithDetails(CARD_ID)).thenReturn(Optional.of(testCard));

        CardDTO result = cardService.getCardById(CARD_ID);

        assertThat(result.id()).isEqualTo(CARD_ID);
        assertThat(result.boardId()).isEqualTo(BOARD_ID);
        assertThat(result.listId()).isEqualTo(LIST_ID);
        assertThat(result.labels()).isEmpty();
    }

    @Test
    void getCardById_WithInvalidId_ShouldThrowException() {
        when(cardRepository.findByIdWithDetails(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> cardService.getCardById(99L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Card");
    }

    // --- createCard ---

    @Test
    void createCard_WithoutPosition_ShouldAppendToEndOfList() {
        when(listRepository.findByIdForUpdate(LIST_ID)).thenReturn(Optional.of(testList));
        when(cardRepository.countByListId(LIST_ID)).thenReturn(2L);
        when(listRepository.findById(LIST_ID)).thenReturn(Optional.of(testList));
        when(userRepository.findById(CREATOR_ID)).thenReturn(Optional.of(creator));
        whenSavingCardReturnIt();

        CardDTO result = cardService.createCard(request(null, null), CREATOR_ID);

        assertThat(result.position()).isEqualTo(2);

        // Appending touches no existing row, so the renumbering query must not run at all.
        verify(cardRepository, never()).incrementPositionsFrom(anyLong(), anyInt());
    }

    @Test
    void createCard_WithExplicitPosition_ShouldShiftFollowingCardsDown() {
        when(listRepository.findByIdForUpdate(LIST_ID)).thenReturn(Optional.of(testList));
        when(cardRepository.countByListId(LIST_ID)).thenReturn(3L);
        when(listRepository.findById(LIST_ID)).thenReturn(Optional.of(testList));
        when(userRepository.findById(CREATOR_ID)).thenReturn(Optional.of(creator));
        whenSavingCardReturnIt();

        CardDTO result = cardService.createCard(request(1, null), CREATOR_ID);

        assertThat(result.position()).isEqualTo(1);
        verify(cardRepository).incrementPositionsFrom(LIST_ID, 1);
    }

    /**
     * The list row is locked before the card count is read: the position of a new card is derived
     * from that count, so a concurrent insert must not be able to compute the same one.
     */
    @Test
    void createCard_ShouldLockTheListBeforeCountingCards() {
        when(listRepository.findByIdForUpdate(LIST_ID)).thenReturn(Optional.of(testList));
        when(cardRepository.countByListId(LIST_ID)).thenReturn(0L);
        when(listRepository.findById(LIST_ID)).thenReturn(Optional.of(testList));
        when(userRepository.findById(CREATOR_ID)).thenReturn(Optional.of(creator));
        whenSavingCardReturnIt();

        cardService.createCard(request(null, null), CREATOR_ID);

        InOrder inOrder = inOrder(listRepository, cardRepository);
        inOrder.verify(listRepository).findByIdForUpdate(LIST_ID);
        inOrder.verify(cardRepository).countByListId(LIST_ID);
        inOrder.verify(cardRepository).save(any(Card.class));
    }

    @Test
    void createCard_WithUnknownListId_ShouldThrowResourceNotFoundException() {
        when(listRepository.findByIdForUpdate(LIST_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> cardService.createCard(request(null, null), CREATOR_ID))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("List");

        verify(cardRepository, never()).save(any(Card.class));
    }

    /**
     * An unknown assignee id is a bad request, not a card that quietly ends up unassigned.
     */
    @Test
    void createCard_WithUnknownAssignee_ShouldThrowResourceNotFoundException() {
        when(listRepository.findByIdForUpdate(LIST_ID)).thenReturn(Optional.of(testList));
        when(listRepository.findById(LIST_ID)).thenReturn(Optional.of(testList));
        when(userRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> cardService.createCard(request(null, 99L), CREATOR_ID))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("User");

        verify(cardRepository, never()).save(any(Card.class));
    }

    @Test
    void createCard_WithUnknownCreator_ShouldThrowResourceNotFoundException() {
        when(listRepository.findByIdForUpdate(LIST_ID)).thenReturn(Optional.of(testList));
        when(listRepository.findById(LIST_ID)).thenReturn(Optional.of(testList));
        when(userRepository.findById(CREATOR_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> cardService.createCard(request(null, null), CREATOR_ID))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("User");

        verify(cardRepository, never()).save(any(Card.class));
    }

    @Test
    void createCard_WithAssigneeNotOnTheBoard_ShouldAddThemAsMember() {
        when(listRepository.findByIdForUpdate(LIST_ID)).thenReturn(Optional.of(testList));
        when(listRepository.findById(LIST_ID)).thenReturn(Optional.of(testList));
        when(userRepository.findById(ASSIGNEE_ID)).thenReturn(Optional.of(assignee));
        when(userRepository.findById(CREATOR_ID)).thenReturn(Optional.of(creator));
        when(boardMemberRepository.existsByBoardIdAndUserId(BOARD_ID, ASSIGNEE_ID)).thenReturn(false);
        whenSavingCardReturnIt();

        CardDTO result = cardService.createCard(request(null, ASSIGNEE_ID), CREATOR_ID);

        assertThat(result.assignedToId()).isEqualTo(ASSIGNEE_ID);
        assertThat(result.assignedToUsername()).isEqualTo("assignee");
        verify(boardMemberRepository).save(argThat((BoardMember member) ->
                member.getUser() == assignee
                        && member.getBoard() == testBoard
                        && member.getRole() == BoardMemberRole.MEMBER));
    }

    @Test
    void createCard_WithAssigneeAlreadyOnTheBoard_ShouldNotAddThemAgain() {
        when(listRepository.findByIdForUpdate(LIST_ID)).thenReturn(Optional.of(testList));
        when(listRepository.findById(LIST_ID)).thenReturn(Optional.of(testList));
        when(userRepository.findById(ASSIGNEE_ID)).thenReturn(Optional.of(assignee));
        when(userRepository.findById(CREATOR_ID)).thenReturn(Optional.of(creator));
        when(boardMemberRepository.existsByBoardIdAndUserId(BOARD_ID, ASSIGNEE_ID)).thenReturn(true);
        whenSavingCardReturnIt();

        cardService.createCard(request(null, ASSIGNEE_ID), CREATOR_ID);

        verify(boardMemberRepository, never()).save(any(BoardMember.class));
    }

    @Test
    void createCard_WithoutAssignee_ShouldNotTouchBoardMembership() {
        when(listRepository.findByIdForUpdate(LIST_ID)).thenReturn(Optional.of(testList));
        when(listRepository.findById(LIST_ID)).thenReturn(Optional.of(testList));
        when(userRepository.findById(CREATOR_ID)).thenReturn(Optional.of(creator));
        whenSavingCardReturnIt();

        CardDTO result = cardService.createCard(request(null, null), CREATOR_ID);

        assertThat(result.assignedToId()).isNull();
        verifyNoInteractions(boardMemberRepository);
    }

    @Test
    void createCard_ShouldPublishCardCreatedEventCarryingTheDto() {
        when(listRepository.findByIdForUpdate(LIST_ID)).thenReturn(Optional.of(testList));
        when(listRepository.findById(LIST_ID)).thenReturn(Optional.of(testList));
        when(userRepository.findById(CREATOR_ID)).thenReturn(Optional.of(creator));
        whenSavingCardReturnIt();

        CardDTO result = cardService.createCard(request(null, null), CREATOR_ID);

        ArgumentCaptor<CardCreatedAppEvent> captor =
                ArgumentCaptor.forClass(CardCreatedAppEvent.class);
        verify(eventPublisher).publishEvent(captor.capture());

        CardCreatedAppEvent event = captor.getValue();
        assertThat(event.cardId()).isEqualTo(CARD_ID);
        assertThat(event.boardId()).isEqualTo(BOARD_ID);
        assertThat(event.boardName()).isEqualTo("Test Board");
        assertThat(event.listId()).isEqualTo(LIST_ID);
        assertThat(event.listName()).isEqualTo("To Do");
        assertThat(event.createdByUserId()).isEqualTo(CREATOR_ID);
        assertThat(event.createdByUsername()).isEqualTo("testuser");
        assertThat(event.priority()).isEqualTo(Priority.MEDIUM);
        // The DTO travels on the event so the WebSocket listener does not re-read the card.
        assertThat(event.cardDTO()).isEqualTo(result);
    }

    @Test
    void createCard_ShouldRecordCardCreatedActivity() {
        when(listRepository.findByIdForUpdate(LIST_ID)).thenReturn(Optional.of(testList));
        when(listRepository.findById(LIST_ID)).thenReturn(Optional.of(testList));
        when(userRepository.findById(CREATOR_ID)).thenReturn(Optional.of(creator));
        whenSavingCardReturnIt();

        cardService.createCard(request(null, null), CREATOR_ID);

        verify(activityLogService).record(argThat(record ->
                record.type() == ActivityType.CARD_CREATED
                        && record.board() == testBoard
                        && record.userId().equals(CREATOR_ID)
                        && record.details().get("card_title").equals("New Card")));
    }

    @Test
    void createCard_WithDueDate_ShouldStoreItAtStartOfDay() {
        when(listRepository.findByIdForUpdate(LIST_ID)).thenReturn(Optional.of(testList));
        when(listRepository.findById(LIST_ID)).thenReturn(Optional.of(testList));
        when(userRepository.findById(CREATOR_ID)).thenReturn(Optional.of(creator));
        whenSavingCardReturnIt();

        CreateCardRequest withDueDate = CreateCardRequest.builder()
                .title("New Card")
                .listId(LIST_ID)
                .dueDate(LocalDate.of(2026, 1, 15))
                .build();

        CardDTO result = cardService.createCard(withDueDate, CREATOR_ID);

        assertThat(result.dueDate()).isEqualTo(LocalDateTime.of(2026, 1, 15, 0, 0));
    }

    // --- updateCard ---

    @Test
    void updateCard_ShouldReplaceEveryEditableField() {
        when(cardRepository.findByIdWithDetails(CARD_ID)).thenReturn(Optional.of(testCard));
        whenSavingCardReturnIt();

        UpdateCardRequest request = UpdateCardRequest.builder()
                .title("Updated Card")
                .description("Updated Description")
                .priority(Priority.HIGH)
                .dueDate(LocalDate.of(2026, 1, 15))
                .build();

        CardDTO result = cardService.updateCard(CARD_ID, request, ACTING_USER_ID);

        assertThat(result.title()).isEqualTo("Updated Card");
        assertThat(result.description()).isEqualTo("Updated Description");
        assertThat(result.priority()).isEqualTo(Priority.HIGH);
        assertThat(result.dueDate()).isEqualTo(LocalDateTime.of(2026, 1, 15, 0, 0));
        assertThat(testCard.getTitle()).isEqualTo("Updated Card");
    }

    /**
     * PUT replaces the card, so an omitted assignee clears it. Resolving nothing also means the
     * user table is not touched at all on this path.
     */
    @Test
    void updateCard_WithoutAssignee_ShouldUnassignTheCard() {
        testCard.setAssignedTo(assignee);
        when(cardRepository.findByIdWithDetails(CARD_ID)).thenReturn(Optional.of(testCard));
        whenSavingCardReturnIt();

        CardDTO result = cardService.updateCard(CARD_ID, updateRequest(null), ACTING_USER_ID);

        assertThat(result.assignedToId()).isNull();
        assertThat(testCard.getAssignedTo()).isNull();
        verifyNoInteractions(userRepository);
        verifyNoInteractions(boardMemberRepository);
    }

    @Test
    void updateCard_WithoutDueDate_ShouldClearIt() {
        testCard.setDueDate(LocalDateTime.of(2025, 5, 1, 0, 0));
        when(cardRepository.findByIdWithDetails(CARD_ID)).thenReturn(Optional.of(testCard));
        whenSavingCardReturnIt();

        CardDTO result = cardService.updateCard(CARD_ID, updateRequest(null), ACTING_USER_ID);

        assertThat(result.dueDate()).isNull();
    }

    @Test
    void updateCard_WhenAssigneeChanges_ShouldPublishEventFlaggingTheReassignment() {
        when(cardRepository.findByIdWithDetails(CARD_ID)).thenReturn(Optional.of(testCard));
        when(userRepository.findById(ASSIGNEE_ID)).thenReturn(Optional.of(assignee));
        when(boardMemberRepository.existsByBoardIdAndUserId(BOARD_ID, ASSIGNEE_ID)).thenReturn(true);
        whenSavingCardReturnIt();

        cardService.updateCard(CARD_ID, updateRequest(ASSIGNEE_ID), ACTING_USER_ID);

        ArgumentCaptor<CardUpdatedAppEvent> captor =
                ArgumentCaptor.forClass(CardUpdatedAppEvent.class);
        verify(eventPublisher).publishEvent(captor.capture());

        CardUpdatedAppEvent event = captor.getValue();
        assertThat(event.assigneeChanged()).isTrue();
        assertThat(event.assignedToUserId()).isEqualTo(ASSIGNEE_ID);
        assertThat(event.updatedByUserId()).isEqualTo(ACTING_USER_ID);
        assertThat(event.boardId()).isEqualTo(BOARD_ID);
    }

    /**
     * Only a change of assignee is worth notifying about: re-sending the same assignee must leave
     * {@code assigneeChanged} false so an edit to the title does not look like a reassignment.
     */
    @Test
    void updateCard_WhenAssigneeIsUnchanged_ShouldNotFlagTheReassignment() {
        testCard.setAssignedTo(assignee);
        when(cardRepository.findByIdWithDetails(CARD_ID)).thenReturn(Optional.of(testCard));
        when(userRepository.findById(ASSIGNEE_ID)).thenReturn(Optional.of(assignee));
        when(boardMemberRepository.existsByBoardIdAndUserId(BOARD_ID, ASSIGNEE_ID)).thenReturn(true);
        whenSavingCardReturnIt();

        cardService.updateCard(CARD_ID, updateRequest(ASSIGNEE_ID), ACTING_USER_ID);

        ArgumentCaptor<CardUpdatedAppEvent> captor =
                ArgumentCaptor.forClass(CardUpdatedAppEvent.class);
        verify(eventPublisher).publishEvent(captor.capture());

        assertThat(captor.getValue().assigneeChanged()).isFalse();
    }

    @Test
    void updateCard_WhenUnassigningACard_ShouldFlagTheReassignment() {
        testCard.setAssignedTo(assignee);
        when(cardRepository.findByIdWithDetails(CARD_ID)).thenReturn(Optional.of(testCard));
        whenSavingCardReturnIt();

        cardService.updateCard(CARD_ID, updateRequest(null), ACTING_USER_ID);

        ArgumentCaptor<CardUpdatedAppEvent> captor =
                ArgumentCaptor.forClass(CardUpdatedAppEvent.class);
        verify(eventPublisher).publishEvent(captor.capture());

        assertThat(captor.getValue().assigneeChanged()).isTrue();
        assertThat(captor.getValue().assignedToUserId()).isNull();
    }

    @Test
    void updateCard_WithAssigneeNotOnTheBoard_ShouldAddThemAsMember() {
        when(cardRepository.findByIdWithDetails(CARD_ID)).thenReturn(Optional.of(testCard));
        when(userRepository.findById(ASSIGNEE_ID)).thenReturn(Optional.of(assignee));
        when(boardMemberRepository.existsByBoardIdAndUserId(BOARD_ID, ASSIGNEE_ID)).thenReturn(false);
        whenSavingCardReturnIt();

        cardService.updateCard(CARD_ID, updateRequest(ASSIGNEE_ID), ACTING_USER_ID);

        verify(boardMemberRepository).save(argThat((BoardMember member) ->
                member.getUser() == assignee && member.getRole() == BoardMemberRole.MEMBER));
    }

    @Test
    void updateCard_WithInvalidId_ShouldThrowResourceNotFoundException() {
        when(cardRepository.findByIdWithDetails(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> cardService.updateCard(99L, updateRequest(null), ACTING_USER_ID))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Card");

        verify(cardRepository, never()).save(any(Card.class));
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void updateCard_WithUnknownAssignee_ShouldThrowResourceNotFoundException() {
        when(cardRepository.findByIdWithDetails(CARD_ID)).thenReturn(Optional.of(testCard));
        when(userRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> cardService.updateCard(CARD_ID, updateRequest(99L), ACTING_USER_ID))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("User");

        verify(cardRepository, never()).save(any(Card.class));
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void updateCard_ShouldRecordActivityAttributedToTheActingUser() {
        when(cardRepository.findByIdWithDetails(CARD_ID)).thenReturn(Optional.of(testCard));
        whenSavingCardReturnIt();

        cardService.updateCard(CARD_ID, updateRequest(null), ACTING_USER_ID);

        verify(activityLogService).record(argThat(record ->
                record.type() == ActivityType.CARD_UPDATED
                        && record.board() == testBoard
                        && record.userId().equals(ACTING_USER_ID)));
    }

    // --- deleteCard ---

    @Test
    void deleteCard_ShouldDeleteTheCardAndCloseThePositionGap() {
        when(cardRepository.findByIdWithDetails(CARD_ID)).thenReturn(Optional.of(testCard));
        when(listRepository.findByIdForUpdate(LIST_ID)).thenReturn(Optional.of(testList));

        Long result = cardService.deleteCard(CARD_ID, ACTING_USER_ID);

        // The board id is returned so the caller's @CacheEvict key can be derived from the result.
        assertThat(result).isEqualTo(BOARD_ID);
        verify(cardRepository).delete(testCard);
        verify(cardRepository).decrementPositionsAfter(LIST_ID, 2);
    }

    /**
     * The renumbering has to happen behind the same list lock the create path takes, or a
     * concurrent insert computes its position from rows this transaction is about to shift.
     */
    @Test
    void deleteCard_ShouldLockTheListBeforeRenumbering() {
        when(cardRepository.findByIdWithDetails(CARD_ID)).thenReturn(Optional.of(testCard));
        when(listRepository.findByIdForUpdate(LIST_ID)).thenReturn(Optional.of(testList));

        cardService.deleteCard(CARD_ID, ACTING_USER_ID);

        InOrder inOrder = inOrder(listRepository, cardRepository);
        inOrder.verify(listRepository).findByIdForUpdate(LIST_ID);
        inOrder.verify(cardRepository).delete(testCard);
        inOrder.verify(cardRepository).decrementPositionsAfter(LIST_ID, 2);
    }

    @Test
    void deleteCard_WithInvalidId_ShouldThrowResourceNotFoundException() {
        when(cardRepository.findByIdWithDetails(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> cardService.deleteCard(99L, ACTING_USER_ID))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Card");

        verify(cardRepository, never()).delete(any(Card.class));
        verify(cardRepository, never()).decrementPositionsAfter(anyLong(), anyInt());
    }

    @Test
    void deleteCard_WhenTheListCannotBeLocked_ShouldThrowResourceNotFoundException() {
        when(cardRepository.findByIdWithDetails(CARD_ID)).thenReturn(Optional.of(testCard));
        when(listRepository.findByIdForUpdate(LIST_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> cardService.deleteCard(CARD_ID, ACTING_USER_ID))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("List");

        verify(cardRepository, never()).delete(any(Card.class));
    }

    @Test
    void deleteCard_ShouldPublishCardDeletedEvent() {
        when(cardRepository.findByIdWithDetails(CARD_ID)).thenReturn(Optional.of(testCard));
        when(listRepository.findByIdForUpdate(LIST_ID)).thenReturn(Optional.of(testList));

        cardService.deleteCard(CARD_ID, ACTING_USER_ID);

        ArgumentCaptor<CardDeletedAppEvent> captor =
                ArgumentCaptor.forClass(CardDeletedAppEvent.class);
        verify(eventPublisher).publishEvent(captor.capture());

        assertThat(captor.getValue().boardId()).isEqualTo(BOARD_ID);
        assertThat(captor.getValue().cardId()).isEqualTo(CARD_ID);
        assertThat(captor.getValue().listId()).isEqualTo(LIST_ID);
    }

    /**
     * The title and board are read off the entity before it is removed; logging after the delete
     * would otherwise describe a card that can no longer be navigated.
     */
    @Test
    void deleteCard_ShouldRecordActivityNamingTheDeletedCard() {
        when(cardRepository.findByIdWithDetails(CARD_ID)).thenReturn(Optional.of(testCard));
        when(listRepository.findByIdForUpdate(LIST_ID)).thenReturn(Optional.of(testList));

        cardService.deleteCard(CARD_ID, ACTING_USER_ID);

        verify(activityLogService).record(argThat(record ->
                record.type() == ActivityType.CARD_DELETED
                        && record.board() == testBoard
                        && record.userId().equals(ACTING_USER_ID)
                        && record.details().get("card_title").equals("Test Card")));
    }

    // --- helpers ---

    private static CreateCardRequest request(Integer position, Long assignedToId) {
        return CreateCardRequest.builder()
                .title("New Card")
                .description("New Description")
                .listId(LIST_ID)
                .position(position)
                .assignedToId(assignedToId)
                .build();
    }

    private static UpdateCardRequest updateRequest(Long assignedToId) {
        return UpdateCardRequest.builder()
                .title("Updated Card")
                .description("Updated Description")
                .priority(Priority.HIGH)
                .assignedToId(assignedToId)
                .build();
    }

    /** Mirrors JPA: the saved entity comes back with an id, otherwise unchanged. */
    private void whenSavingCardReturnIt() {
        when(cardRepository.save(any(Card.class))).thenAnswer(invocation -> {
            Card saved = invocation.getArgument(0);
            saved.setId(CARD_ID);
            return saved;
        });
    }
}
