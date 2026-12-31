package com.taskboard.service;

import com.taskboard.exception.ConflictException;
import com.taskboard.exception.InvalidRequestException;
import com.taskboard.exception.ResourceNotFoundException;
import com.taskboard.model.dto.request.CardMoveDTO;
import com.taskboard.model.dto.response.CardDTO;
import com.taskboard.model.entity.ActivityType;
import com.taskboard.model.entity.Board;
import com.taskboard.model.entity.BoardList;
import com.taskboard.model.entity.Card;
import com.taskboard.model.entity.Priority;
import com.taskboard.model.entity.User;
import com.taskboard.repository.CardRepository;
import com.taskboard.repository.CardRepository.CardSlotProjection;
import com.taskboard.repository.ListRepository;
import com.taskboard.repository.UserRepository;
import com.taskboard.service.event.CardMovedAppEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link CardMovementService}.
 *
 * <p>These cover the position arithmetic and the lock/re-read protocol with mocked repositories.
 * The behaviour under genuine concurrency — that positions stay a contiguous 0..n-1 range while
 * several transactions move the same card — is asserted against a real database in
 * {@code CardMovePositionConcurrencyTest}; nothing here repeats that.
 */
@ExtendWith(MockitoExtension.class)
class CardMovementServiceTest {

    private static final Long CARD_ID = 1000L;
    private static final Long SOURCE_LIST_ID = 10L;
    private static final Long TARGET_LIST_ID = 20L;
    private static final Long BOARD_ID = 100L;
    private static final Long OTHER_BOARD_ID = 200L;
    private static final Long USER_ID = 1L;

    @Mock
    private CardRepository cardRepository;

    @Mock
    private ListRepository listRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private ActivityLogService activityLogService;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @InjectMocks
    private CardMovementService cardMovementService;

    private User mover;
    private Board testBoard;
    private BoardList sourceList;
    private BoardList targetList;
    private Card testCard;

    @BeforeEach
    void setUp() {
        mover = User.builder()
                .id(USER_ID)
                .username("testuser")
                .email("test@example.com")
                .fullName("Test User")
                .active(true)
                .build();

        testBoard = Board.builder()
                .id(BOARD_ID)
                .name("Test Board")
                .owner(mover)
                .archived(false)
                .build();

        sourceList = BoardList.builder()
                .id(SOURCE_LIST_ID)
                .name("To Do")
                .board(testBoard)
                .position(0)
                .build();

        targetList = BoardList.builder()
                .id(TARGET_LIST_ID)
                .name("In Progress")
                .board(testBoard)
                .position(1)
                .build();

        testCard = Card.builder()
                .id(CARD_ID)
                .title("Test Card")
                .list(sourceList)
                .position(1)
                .priority(Priority.MEDIUM)
                .build();
    }

    // --- moving within one list ---

    @Test
    void moveCard_WithinSameListToLaterPosition_ShouldShiftTheCardsBetweenDown() {
        givenCardIsAt(SOURCE_LIST_ID, 1);
        givenTargetListHasCards(SOURCE_LIST_ID, 4);
        givenMoveIsResolvable(sourceList);

        CardDTO result = cardMovementService.moveCard(CARD_ID, new CardMoveDTO(SOURCE_LIST_ID, 3), USER_ID);

        assertThat(result.position()).isEqualTo(3);
        assertThat(result.listId()).isEqualTo(SOURCE_LIST_ID);
        verify(cardRepository).shiftDownBetween(SOURCE_LIST_ID, 1, 3);
        verify(cardRepository, never()).shiftUpBetween(anyLong(), anyInt(), anyInt());

        // A move inside one list never renumbers another list.
        verify(cardRepository, never()).decrementPositionsAfter(anyLong(), anyInt());
        verify(cardRepository, never()).incrementPositionsFrom(anyLong(), anyInt());
    }

    @Test
    void moveCard_WithinSameListToEarlierPosition_ShouldShiftTheCardsBetweenUp() {
        givenCardIsAt(SOURCE_LIST_ID, 3);
        givenTargetListHasCards(SOURCE_LIST_ID, 4);
        givenMoveIsResolvable(sourceList);

        CardDTO result = cardMovementService.moveCard(CARD_ID, new CardMoveDTO(SOURCE_LIST_ID, 0), USER_ID);

        assertThat(result.position()).isZero();
        verify(cardRepository).shiftUpBetween(SOURCE_LIST_ID, 3, 0);
        verify(cardRepository, never()).shiftDownBetween(anyLong(), anyInt(), anyInt());
    }

    @Test
    void moveCard_ToTheSamePosition_ShouldNotShiftAnything() {
        givenCardIsAt(SOURCE_LIST_ID, 2);
        givenTargetListHasCards(SOURCE_LIST_ID, 4);
        givenMoveIsResolvable(sourceList);

        CardDTO result = cardMovementService.moveCard(CARD_ID, new CardMoveDTO(SOURCE_LIST_ID, 2), USER_ID);

        assertThat(result.position()).isEqualTo(2);
        verify(cardRepository, never()).shiftUpBetween(anyLong(), anyInt(), anyInt());
        verify(cardRepository, never()).shiftDownBetween(anyLong(), anyInt(), anyInt());
    }

    /**
     * Within its own list the card already occupies a slot, so the last valid index is
     * {@code count - 1}. An unclamped position past the end would leave a gap that the shift
     * queries, which assume a contiguous range, cannot close.
     */
    @Test
    void moveCard_WithinSameListPastTheEnd_ShouldClampToTheLastIndex() {
        givenCardIsAt(SOURCE_LIST_ID, 0);
        givenTargetListHasCards(SOURCE_LIST_ID, 3);
        givenMoveIsResolvable(sourceList);

        CardDTO result = cardMovementService.moveCard(CARD_ID, new CardMoveDTO(SOURCE_LIST_ID, 99), USER_ID);

        assertThat(result.position()).isEqualTo(2);
        verify(cardRepository).shiftDownBetween(SOURCE_LIST_ID, 0, 2);
    }

    @Test
    void moveCard_WithNegativePosition_ShouldClampToTheFirstSlot() {
        givenCardIsAt(SOURCE_LIST_ID, 2);
        givenTargetListHasCards(SOURCE_LIST_ID, 4);
        givenMoveIsResolvable(sourceList);

        // Bean validation rejects a negative position at the controller; the service clamps it too
        // rather than feeding it to the shift arithmetic.
        CardDTO result = cardMovementService.moveCard(CARD_ID, new CardMoveDTO(SOURCE_LIST_ID, -5), USER_ID);

        assertThat(result.position()).isZero();
        verify(cardRepository).shiftUpBetween(SOURCE_LIST_ID, 2, 0);
    }

    @Test
    void moveCard_WithinASingleCardList_ShouldClampToZero() {
        givenCardIsAt(SOURCE_LIST_ID, 0);
        givenTargetListHasCards(SOURCE_LIST_ID, 1);
        givenMoveIsResolvable(sourceList);

        CardDTO result = cardMovementService.moveCard(CARD_ID, new CardMoveDTO(SOURCE_LIST_ID, 7), USER_ID);

        assertThat(result.position()).isZero();
        verify(cardRepository, never()).shiftDownBetween(anyLong(), anyInt(), anyInt());
    }

    // --- moving across lists ---

    @Test
    void moveCard_ToAnotherList_ShouldCloseTheSourceGapAndMakeRoomInTheTarget() {
        givenCardIsAt(SOURCE_LIST_ID, 2);
        givenTargetListHasCards(TARGET_LIST_ID, 3);
        givenMoveIsResolvable(targetList);

        CardDTO result = cardMovementService.moveCard(CARD_ID, new CardMoveDTO(TARGET_LIST_ID, 1), USER_ID);

        assertThat(result.listId()).isEqualTo(TARGET_LIST_ID);
        assertThat(result.listName()).isEqualTo("In Progress");
        assertThat(result.position()).isEqualTo(1);
        verify(cardRepository).decrementPositionsAfter(SOURCE_LIST_ID, 2);
        verify(cardRepository).incrementPositionsFrom(TARGET_LIST_ID, 1);
        verify(cardRepository, never()).shiftUpBetween(anyLong(), anyInt(), anyInt());
        verify(cardRepository, never()).shiftDownBetween(anyLong(), anyInt(), anyInt());
    }

    /**
     * Moving into another list adds a card, so the last valid index is {@code count} — one past
     * the existing entries, unlike the same-list case.
     */
    @Test
    void moveCard_ToAnotherListPastTheEnd_ShouldClampToTheCardCount() {
        givenCardIsAt(SOURCE_LIST_ID, 0);
        givenTargetListHasCards(TARGET_LIST_ID, 2);
        givenMoveIsResolvable(targetList);

        CardDTO result = cardMovementService.moveCard(CARD_ID, new CardMoveDTO(TARGET_LIST_ID, 99), USER_ID);

        assertThat(result.position()).isEqualTo(2);
        verify(cardRepository).incrementPositionsFrom(TARGET_LIST_ID, 2);
    }

    @Test
    void moveCard_IntoAnEmptyList_ShouldLandAtPositionZero() {
        givenCardIsAt(SOURCE_LIST_ID, 1);
        givenTargetListHasCards(TARGET_LIST_ID, 0);
        givenMoveIsResolvable(targetList);

        CardDTO result = cardMovementService.moveCard(CARD_ID, new CardMoveDTO(TARGET_LIST_ID, 4), USER_ID);

        assertThat(result.position()).isZero();
        verify(cardRepository).incrementPositionsFrom(TARGET_LIST_ID, 0);
    }

    /**
     * Both affected list rows are locked, and always in ascending id order so two moves touching
     * the same pair of lists cannot deadlock against each other.
     */
    @Test
    void moveCard_ToAnotherList_ShouldLockBothListRows() {
        givenCardIsAt(SOURCE_LIST_ID, 0);
        givenTargetListHasCards(TARGET_LIST_ID, 1);
        givenMoveIsResolvable(targetList);

        cardMovementService.moveCard(CARD_ID, new CardMoveDTO(TARGET_LIST_ID, 0), USER_ID);

        verify(listRepository).findByIdForUpdate(SOURCE_LIST_ID);
        verify(listRepository).findByIdForUpdate(TARGET_LIST_ID);
    }

    @Test
    void moveCard_WithinSameList_ShouldLockThatListOnce() {
        givenCardIsAt(SOURCE_LIST_ID, 0);
        givenTargetListHasCards(SOURCE_LIST_ID, 2);
        givenMoveIsResolvable(sourceList);

        cardMovementService.moveCard(CARD_ID, new CardMoveDTO(SOURCE_LIST_ID, 1), USER_ID);

        // Source and target are the same row, and the lock list is de-duplicated before locking.
        verify(listRepository, times(1)).findByIdForUpdate(SOURCE_LIST_ID);
    }

    // --- side effects ---

    @Test
    void moveCard_ShouldPublishCardMovedEventDescribingBothEnds() {
        givenCardIsAt(SOURCE_LIST_ID, 2);
        givenTargetListHasCards(TARGET_LIST_ID, 3);
        givenMoveIsResolvable(targetList);

        CardDTO result = cardMovementService.moveCard(CARD_ID, new CardMoveDTO(TARGET_LIST_ID, 1), USER_ID);

        ArgumentCaptor<CardMovedAppEvent> captor = ArgumentCaptor.forClass(CardMovedAppEvent.class);
        verify(eventPublisher).publishEvent(captor.capture());

        CardMovedAppEvent event = captor.getValue();
        assertThat(event.cardId()).isEqualTo(CARD_ID);
        assertThat(event.boardId()).isEqualTo(BOARD_ID);
        assertThat(event.fromListId()).isEqualTo(SOURCE_LIST_ID);
        assertThat(event.fromListName()).isEqualTo("To Do");
        assertThat(event.fromPosition()).isEqualTo(2);
        assertThat(event.toListId()).isEqualTo(TARGET_LIST_ID);
        assertThat(event.toListName()).isEqualTo("In Progress");
        assertThat(event.toPosition()).isEqualTo(1);
        assertThat(event.movedByUserId()).isEqualTo(USER_ID);
        assertThat(event.movedByUsername()).isEqualTo("testuser");
        assertThat(event.cardDTO()).isEqualTo(result);
    }

    /**
     * The origin reported in the event and the activity entry is the list read under the lock, not
     * the one the caller's stale card pointed at.
     */
    @Test
    void moveCard_ShouldRecordActivityNamingBothLists() {
        givenCardIsAt(SOURCE_LIST_ID, 0);
        givenTargetListHasCards(TARGET_LIST_ID, 1);
        givenMoveIsResolvable(targetList);

        cardMovementService.moveCard(CARD_ID, new CardMoveDTO(TARGET_LIST_ID, 0), USER_ID);

        verify(activityLogService).record(argThat(record ->
                record.type() == ActivityType.CARD_MOVED
                        && record.board() == testBoard
                        && record.userId().equals(USER_ID)
                        && record.details().get("from_list").equals("To Do")
                        && record.details().get("to_list").equals("In Progress")));
    }

    // --- missing entities ---

    @Test
    void moveCard_WithUnknownCardId_ShouldThrowResourceNotFoundException() {
        when(cardRepository.findByIdWithDetails(CARD_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() ->
                cardMovementService.moveCard(CARD_ID, new CardMoveDTO(TARGET_LIST_ID, 0), USER_ID))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Card");

        verify(cardRepository, never()).save(any(Card.class));
    }

    @Test
    void moveCard_WithUnknownTargetList_ShouldThrowResourceNotFoundException() {
        when(cardRepository.findByIdWithDetails(CARD_ID)).thenReturn(Optional.of(testCard));
        when(listRepository.findById(TARGET_LIST_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() ->
                cardMovementService.moveCard(CARD_ID, new CardMoveDTO(TARGET_LIST_ID, 0), USER_ID))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("List");

        verify(cardRepository, never()).save(any(Card.class));
    }

    @Test
    void moveCard_WithUnknownUserId_ShouldThrowResourceNotFoundException() {
        when(cardRepository.findByIdWithDetails(CARD_ID)).thenReturn(Optional.of(testCard));
        when(listRepository.findById(TARGET_LIST_ID)).thenReturn(Optional.of(targetList));
        when(userRepository.findById(USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() ->
                cardMovementService.moveCard(CARD_ID, new CardMoveDTO(TARGET_LIST_ID, 0), USER_ID))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("User");

        verify(cardRepository, never()).save(any(Card.class));
    }

    @Test
    void moveCard_WhenTheListVanishesBeforeItCanBeLocked_ShouldThrowResourceNotFoundException() {
        when(cardRepository.findByIdWithDetails(CARD_ID)).thenReturn(Optional.of(testCard));
        when(listRepository.findById(TARGET_LIST_ID)).thenReturn(Optional.of(targetList));
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(mover));
        when(cardRepository.findSlotById(CARD_ID))
                .thenReturn(Optional.of(slot(SOURCE_LIST_ID, 0)));
        when(listRepository.findByIdForUpdate(anyLong())).thenReturn(Optional.empty());

        assertThatThrownBy(() ->
                cardMovementService.moveCard(CARD_ID, new CardMoveDTO(TARGET_LIST_ID, 0), USER_ID))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("List");

        verify(cardRepository, never()).save(any(Card.class));
    }

    // --- cross-board moves ---

    @Test
    void moveCard_ToAListOnAnotherBoard_ShouldThrowInvalidRequestException() {
        BoardList foreignList = BoardList.builder()
                .id(TARGET_LIST_ID)
                .name("Someone else's list")
                .board(Board.builder().id(OTHER_BOARD_ID).name("Other Board").build())
                .position(0)
                .build();
        when(cardRepository.findByIdWithDetails(CARD_ID)).thenReturn(Optional.of(testCard));
        when(listRepository.findById(TARGET_LIST_ID)).thenReturn(Optional.of(foreignList));
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(mover));

        assertThatThrownBy(() ->
                cardMovementService.moveCard(CARD_ID, new CardMoveDTO(TARGET_LIST_ID, 0), USER_ID))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("different board");

        // Rejected before any row is locked or renumbered.
        verifyNoInteractions(activityLogService, eventPublisher);
        verify(listRepository, never()).findByIdForUpdate(anyLong());
    }

    /**
     * The pre-lock check reads the card's own list, which may be stale. If the committed slot
     * turns out to sit on another board — the card was moved away while this transaction waited
     * for the locks — the move must still be refused rather than renumbering a foreign board.
     */
    @Test
    void moveCard_WhenTheCardMovedToAnotherBoardBeforeTheLock_ShouldThrowInvalidRequestException() {
        when(cardRepository.findByIdWithDetails(CARD_ID)).thenReturn(Optional.of(testCard));
        when(listRepository.findById(TARGET_LIST_ID)).thenReturn(Optional.of(targetList));
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(mover));
        when(cardRepository.findSlotById(CARD_ID))
                .thenReturn(Optional.of(new Slot(SOURCE_LIST_ID, "To Do", OTHER_BOARD_ID, 0)));
        when(listRepository.findByIdForUpdate(anyLong())).thenReturn(Optional.of(sourceList));

        assertThatThrownBy(() ->
                cardMovementService.moveCard(CARD_ID, new CardMoveDTO(TARGET_LIST_ID, 0), USER_ID))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("different board");

        verify(cardRepository, never()).save(any(Card.class));
        verify(cardRepository, never()).countByListId(anyLong());
    }

    // --- the lock / re-read protocol ---

    /**
     * The slot is re-read after the locks are taken. When the first read was stale, the card's new
     * list is locked too and the slot read again — and the shift ranges are then computed from
     * that second reading, not from the list the caller's card pointed at.
     */
    @Test
    void moveCard_WhenTheCardMovedBeforeTheLock_ShouldRecomputeFromTheListItActuallySitsIn() {
        Long interveningListId = 30L;
        BoardList interveningList = BoardList.builder()
                .id(interveningListId)
                .name("Review")
                .board(testBoard)
                .position(2)
                .build();
        when(cardRepository.findByIdWithDetails(CARD_ID)).thenReturn(Optional.of(testCard));
        when(listRepository.findById(TARGET_LIST_ID)).thenReturn(Optional.of(targetList));
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(mover));
        when(cardRepository.findSlotById(CARD_ID))
                .thenReturn(Optional.of(slot(SOURCE_LIST_ID, 1)))
                .thenReturn(Optional.of(new Slot(interveningListId, "Review", BOARD_ID, 4)));
        when(listRepository.findByIdForUpdate(anyLong())).thenReturn(Optional.of(interveningList));
        when(cardRepository.countByListId(TARGET_LIST_ID)).thenReturn(2L);
        whenSavingCardReturnIt();

        CardDTO result = cardMovementService.moveCard(CARD_ID, new CardMoveDTO(TARGET_LIST_ID, 0), USER_ID);

        assertThat(result.listId()).isEqualTo(TARGET_LIST_ID);
        // The gap is closed in the list the card really occupied, at the position it really held.
        verify(cardRepository).decrementPositionsAfter(interveningListId, 4);
        verify(cardRepository, never()).decrementPositionsAfter(eq(SOURCE_LIST_ID), anyInt());
        verify(listRepository).findByIdForUpdate(interveningListId);
    }

    /**
     * A card that keeps moving between lists as this transaction takes its locks never yields a
     * slot that is stable under a held lock. After the bounded number of passes the move is
     * refused with a conflict rather than being applied over the wrong rows — a path the
     * Testcontainers concurrency test cannot provoke deterministically.
     */
    @Test
    void moveCard_WhenTheCardKeepsMoving_ShouldThrowConflictException() {
        when(cardRepository.findByIdWithDetails(CARD_ID)).thenReturn(Optional.of(testCard));
        when(listRepository.findById(TARGET_LIST_ID)).thenReturn(Optional.of(targetList));
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(mover));
        AtomicInteger everMovingListId = new AtomicInteger(500);
        when(cardRepository.findSlotById(CARD_ID)).thenAnswer(ignored ->
                Optional.of(new Slot((long) everMovingListId.incrementAndGet(), "Moving", BOARD_ID, 0)));
        when(listRepository.findByIdForUpdate(anyLong())).thenReturn(Optional.of(sourceList));

        assertThatThrownBy(() ->
                cardMovementService.moveCard(CARD_ID, new CardMoveDTO(TARGET_LIST_ID, 0), USER_ID))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("too many people at once");

        // Nothing is renumbered and nothing is saved when the slot never settles.
        verify(cardRepository, never()).save(any(Card.class));
        verify(cardRepository, never()).decrementPositionsAfter(anyLong(), anyInt());
        verify(cardRepository, never()).incrementPositionsFrom(anyLong(), anyInt());
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void moveCard_WhenTheCardDisappearsAfterTheLock_ShouldThrowResourceNotFoundException() {
        when(cardRepository.findByIdWithDetails(CARD_ID)).thenReturn(Optional.of(testCard));
        when(listRepository.findById(TARGET_LIST_ID)).thenReturn(Optional.of(targetList));
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(mover));
        when(cardRepository.findSlotById(CARD_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() ->
                cardMovementService.moveCard(CARD_ID, new CardMoveDTO(TARGET_LIST_ID, 0), USER_ID))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Card");
    }

    /**
     * The shift queries clear the persistence context, so the card is read a second time before it
     * is mutated — without that re-read the entity being saved would be detached.
     */
    @Test
    void moveCard_ShouldRereadTheCardAfterTheShiftQueries() {
        givenCardIsAt(SOURCE_LIST_ID, 0);
        givenTargetListHasCards(TARGET_LIST_ID, 1);
        givenMoveIsResolvable(targetList);

        cardMovementService.moveCard(CARD_ID, new CardMoveDTO(TARGET_LIST_ID, 0), USER_ID);

        verify(cardRepository, times(2)).findByIdWithDetails(CARD_ID);
    }

    // --- helpers ---

    /**
     * Stub the card's committed slot: the same reading is returned on every pass, so the second
     * read confirms the first under the lock and the loop exits immediately.
     */
    private void givenCardIsAt(Long listId, int position) {
        testCard.setPosition(position);
        when(cardRepository.findSlotById(CARD_ID)).thenReturn(Optional.of(slot(listId, position)));
    }

    private void givenTargetListHasCards(Long listId, long count) {
        when(cardRepository.countByListId(listId)).thenReturn(count);
    }

    private void givenMoveIsResolvable(BoardList newList) {
        when(cardRepository.findByIdWithDetails(CARD_ID)).thenReturn(Optional.of(testCard));
        when(listRepository.findById(newList.getId())).thenReturn(Optional.of(newList));
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(mover));
        when(listRepository.findByIdForUpdate(anyLong())).thenReturn(Optional.of(newList));
        whenSavingCardReturnIt();
    }

    private void whenSavingCardReturnIt() {
        when(cardRepository.save(any(Card.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private static CardSlotProjection slot(Long listId, int position) {
        return new Slot(listId, listId.equals(SOURCE_LIST_ID) ? "To Do" : "In Progress",
                BOARD_ID, position);
    }

    /**
     * A plain stand-in for the repository projection — stubbing four getters on a mock per test
     * would add nothing and trip strict-stub checks on the paths that never read all of them.
     */
    private record Slot(Long listId, String listName, Long boardId, Integer position)
            implements CardSlotProjection {

        @Override
        public Long getListId() {
            return listId;
        }

        @Override
        public String getListName() {
            return listName;
        }

        @Override
        public Long getBoardId() {
            return boardId;
        }

        @Override
        public Integer getPosition() {
            return position;
        }
    }
}
