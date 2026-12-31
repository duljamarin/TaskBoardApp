package com.taskboard.service;

import com.taskboard.exception.ResourceNotFoundException;
import com.taskboard.model.dto.request.CreateListRequest;
import com.taskboard.model.dto.request.UpdateListRequest;
import com.taskboard.model.dto.response.ListDTO;
import com.taskboard.model.entity.ActivityType;
import com.taskboard.model.entity.Board;
import com.taskboard.model.entity.BoardList;
import com.taskboard.model.entity.Card;
import com.taskboard.model.entity.Priority;
import com.taskboard.model.entity.User;
import com.taskboard.repository.BoardRepository;
import com.taskboard.repository.CardRepository;
import com.taskboard.repository.ListRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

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
class ListServiceTest {

    @Mock
    private ListRepository listRepository;

    @Mock
    private BoardRepository boardRepository;

    @Mock
    private CardRepository cardRepository;

    @Mock
    private ActivityLogService activityLogService;

    @InjectMocks
    private ListService listService;

    private Board testBoard;
    private BoardList testList;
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

        testList = BoardList.builder()
                .id(100L)
                .name("To Do")
                .board(testBoard)
                .position(0)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();

        testCard = Card.builder()
                .id(1000L)
                .title("Test Card")
                .list(testList)
                .position(0)
                .priority(Priority.MEDIUM)
                .build();

        testList.getCards().add(testCard);
    }

    // --- getListsByBoardId ---

    @Test
    void getListsByBoardId_WithValidBoard_ShouldReturnLists() {
        when(boardRepository.existsById(10L)).thenReturn(true);
        when(listRepository.findByBoardIdOrderByPositionAsc(10L)).thenReturn(List.of(testList));

        List<ListDTO> result = listService.getListsByBoardId(10L);

        assertThat(result).singleElement().satisfies(dto -> {
            assertThat(dto.name()).isEqualTo("To Do");
            assertThat(dto.boardId()).isEqualTo(10L);
        });
    }

    /**
     * The board listing goes through the non-fetching {@code ListDTO.from}, so the cards are left
     * out even though the entity handed over has one. Pinned because the two factories differ only
     * in their name and picking the wrong one is invisible at the call site.
     */
    @Test
    void getListsByBoardId_ShouldUseNonFetchingFactoryAndOmitCards() {
        when(boardRepository.existsById(10L)).thenReturn(true);
        when(listRepository.findByBoardIdOrderByPositionAsc(10L)).thenReturn(List.of(testList));

        List<ListDTO> result = listService.getListsByBoardId(10L);

        assertThat(testList.getCards()).isNotEmpty();
        assertThat(result.getFirst().cards()).isEmpty();
    }

    @Test
    void getListsByBoardId_WithUnknownBoard_ShouldThrowResourceNotFoundException() {
        when(boardRepository.existsById(99L)).thenReturn(false);

        assertThatThrownBy(() -> listService.getListsByBoardId(99L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Board");

        verify(listRepository, never()).findByBoardIdOrderByPositionAsc(anyLong());
    }

    // --- getListById ---

    @Test
    void getListById_WithValidId_ShouldReturnListWithCards() {
        when(listRepository.findByIdWithCards(100L)).thenReturn(Optional.of(testList));

        ListDTO result = listService.getListById(100L);

        assertThat(result.name()).isEqualTo("To Do");
        assertThat(result.cards()).singleElement().satisfies(card -> {
            assertThat(card.title()).isEqualTo("Test Card");
            assertThat(card.listId()).isEqualTo(100L);
            assertThat(card.boardId()).isEqualTo(10L);
        });
    }

    /**
     * The cards' own assignee and labels are warmed by a second query whose result is discarded;
     * without it {@code CardDTO.from} would lazily load them one card at a time.
     */
    @Test
    void getListById_ShouldWarmCardDetailsInOneQuery() {
        when(listRepository.findByIdWithCards(100L)).thenReturn(Optional.of(testList));

        listService.getListById(100L);

        verify(cardRepository).findByListIdWithDetails(100L);
    }

    @Test
    void getListById_WithInvalidId_ShouldThrowResourceNotFoundException() {
        when(listRepository.findByIdWithCards(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> listService.getListById(99L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("List");
    }

    // --- createList ---

    @Test
    void createList_WithoutPosition_ShouldAppendToEnd() {
        CreateListRequest request = CreateListRequest.builder()
                .name("New List")
                .boardId(10L)
                .build();

        when(boardRepository.findByIdAndArchivedFalse(10L)).thenReturn(Optional.of(testBoard));
        when(boardRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(testBoard));
        when(listRepository.countByBoardId(10L)).thenReturn(3L);
        when(listRepository.save(any(BoardList.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ListDTO result = listService.createList(request, 1L);

        assertThat(result.position()).isEqualTo(3);
        // Appending cannot collide with an existing row, so nothing is shifted.
        verify(listRepository, never()).incrementPositionsFrom(anyLong(), anyInt());
    }

    @Test
    void createList_WithPosition_ShouldShiftFollowingLists() {
        CreateListRequest request = CreateListRequest.builder()
                .name("New List")
                .boardId(10L)
                .position(1)
                .build();

        when(boardRepository.findByIdAndArchivedFalse(10L)).thenReturn(Optional.of(testBoard));
        when(boardRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(testBoard));
        when(listRepository.countByBoardId(10L)).thenReturn(3L);
        when(listRepository.save(any(BoardList.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ListDTO result = listService.createList(request, 1L);

        assertThat(result.position()).isEqualTo(1);
        verify(listRepository).incrementPositionsFrom(10L, 1);
    }

    @Test
    void createList_WithPositionPastTheEnd_ShouldClampToListCount() {
        CreateListRequest request = CreateListRequest.builder()
                .name("New List")
                .boardId(10L)
                .position(99)
                .build();

        when(boardRepository.findByIdAndArchivedFalse(10L)).thenReturn(Optional.of(testBoard));
        when(boardRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(testBoard));
        when(listRepository.countByBoardId(10L)).thenReturn(3L);
        when(listRepository.save(any(BoardList.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ListDTO result = listService.createList(request, 1L);

        // Clamped, so the board keeps a contiguous 0..n range for the shift queries to work on.
        assertThat(result.position()).isEqualTo(3);
        verify(listRepository).incrementPositionsFrom(10L, 3);
    }

    @Test
    void createList_ShouldLockTheBoardRowBeforeComputingPosition() {
        CreateListRequest request = CreateListRequest.builder()
                .name("New List")
                .boardId(10L)
                .build();

        when(boardRepository.findByIdAndArchivedFalse(10L)).thenReturn(Optional.of(testBoard));
        when(boardRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(testBoard));
        when(listRepository.countByBoardId(10L)).thenReturn(0L);
        when(listRepository.save(any(BoardList.class))).thenAnswer(invocation -> invocation.getArgument(0));

        listService.createList(request, 1L);

        InOrder inOrder = inOrder(boardRepository, listRepository);
        inOrder.verify(boardRepository).findByIdForUpdate(10L);
        inOrder.verify(listRepository).countByBoardId(10L);
    }

    @Test
    void createList_ShouldRecordListCreatedActivity() {
        CreateListRequest request = CreateListRequest.builder()
                .name("New List")
                .boardId(10L)
                .build();

        when(boardRepository.findByIdAndArchivedFalse(10L)).thenReturn(Optional.of(testBoard));
        when(boardRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(testBoard));
        when(listRepository.countByBoardId(10L)).thenReturn(0L);
        when(listRepository.save(any(BoardList.class))).thenAnswer(invocation -> invocation.getArgument(0));

        listService.createList(request, 7L);

        verify(activityLogService).record(argThat(record ->
                record.type() == ActivityType.LIST_CREATED
                        && record.board() == testBoard
                        && record.userId() == 7L
                        && "New List".equals(record.details().get("list_name"))));
    }

    @Test
    void createList_WithArchivedOrMissingBoard_ShouldThrowResourceNotFoundException() {
        CreateListRequest request = CreateListRequest.builder()
                .name("New List")
                .boardId(99L)
                .build();

        when(boardRepository.findByIdAndArchivedFalse(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> listService.createList(request, 1L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Board");

        verify(listRepository, never()).save(any());
    }

    // --- updateList ---

    @Test
    void updateList_ShouldRenameList() {
        UpdateListRequest request = UpdateListRequest.builder()
                .name("Renamed")
                .build();

        when(listRepository.findById(100L)).thenReturn(Optional.of(testList));
        when(listRepository.save(testList)).thenReturn(testList);

        ListDTO result = listService.updateList(100L, request, 1L);

        assertThat(result.name()).isEqualTo("Renamed");
        assertThat(testList.getName()).isEqualTo("Renamed");
    }

    /**
     * Pins a real inconsistency rather than a desired behaviour: {@code updateList} converts with
     * the non-fetching {@code ListDTO.from}, so a rename answers with an empty {@code cards} array
     * while {@code getListById} answers with the cards populated. A client that refreshes a list
     * from the update response therefore sees its cards vanish.
     */
    @Test
    void updateList_ShouldReturnEmptyCardsUnlikeGetListById() {
        UpdateListRequest request = UpdateListRequest.builder()
                .name("Renamed")
                .build();

        when(listRepository.findById(100L)).thenReturn(Optional.of(testList));
        when(listRepository.save(testList)).thenReturn(testList);

        ListDTO updated = listService.updateList(100L, request, 1L);

        assertThat(testList.getCards()).hasSize(1);
        assertThat(updated.cards()).isEmpty();

        when(listRepository.findByIdWithCards(100L)).thenReturn(Optional.of(testList));
        assertThat(listService.getListById(100L).cards()).hasSize(1);
    }

    @Test
    void updateList_WithLaterPosition_ShouldShiftListsDownAndMove() {
        UpdateListRequest request = UpdateListRequest.builder()
                .name("To Do")
                .position(2)
                .build();

        when(listRepository.findById(100L)).thenReturn(Optional.of(testList));
        when(boardRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(testBoard));
        when(listRepository.countByBoardId(10L)).thenReturn(3L);
        when(listRepository.save(testList)).thenReturn(testList);

        ListDTO result = listService.updateList(100L, request, 1L);

        assertThat(result.position()).isEqualTo(2);
        verify(listRepository).shiftDownBetween(10L, 0, 2);
        verify(listRepository, never()).shiftUpBetween(anyLong(), anyInt(), anyInt());
    }

    @Test
    void updateList_WithEarlierPosition_ShouldShiftListsUpAndMove() {
        testList.setPosition(2);
        UpdateListRequest request = UpdateListRequest.builder()
                .name("To Do")
                .position(0)
                .build();

        when(listRepository.findById(100L)).thenReturn(Optional.of(testList));
        when(boardRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(testBoard));
        when(listRepository.countByBoardId(10L)).thenReturn(3L);
        when(listRepository.save(testList)).thenReturn(testList);

        ListDTO result = listService.updateList(100L, request, 1L);

        assertThat(result.position()).isZero();
        verify(listRepository).shiftUpBetween(10L, 2, 0);
        verify(listRepository, never()).shiftDownBetween(anyLong(), anyInt(), anyInt());
    }

    @Test
    void updateList_WithPositionPastTheEnd_ShouldClampToLastPosition() {
        UpdateListRequest request = UpdateListRequest.builder()
                .name("To Do")
                .position(99)
                .build();

        when(listRepository.findById(100L)).thenReturn(Optional.of(testList));
        when(boardRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(testBoard));
        when(listRepository.countByBoardId(10L)).thenReturn(3L);
        when(listRepository.save(testList)).thenReturn(testList);

        ListDTO result = listService.updateList(100L, request, 1L);

        assertThat(result.position()).isEqualTo(2);
        verify(listRepository).shiftDownBetween(10L, 0, 2);
    }

    @Test
    void updateList_WithUnchangedPosition_ShouldNotRepositionOrLockBoard() {
        UpdateListRequest request = UpdateListRequest.builder()
                .name("To Do")
                .position(0)
                .build();

        when(listRepository.findById(100L)).thenReturn(Optional.of(testList));
        when(listRepository.save(testList)).thenReturn(testList);

        listService.updateList(100L, request, 1L);

        verify(boardRepository, never()).findByIdForUpdate(anyLong());
        verify(listRepository, never()).shiftDownBetween(anyLong(), anyInt(), anyInt());
        verify(listRepository, never()).shiftUpBetween(anyLong(), anyInt(), anyInt());
    }

    @Test
    void updateList_WithoutPosition_ShouldLeaveListWhereItIs() {
        testList.setPosition(2);
        UpdateListRequest request = UpdateListRequest.builder()
                .name("Renamed")
                .build();

        when(listRepository.findById(100L)).thenReturn(Optional.of(testList));
        when(listRepository.save(testList)).thenReturn(testList);

        ListDTO result = listService.updateList(100L, request, 1L);

        assertThat(result.position()).isEqualTo(2);
        verify(boardRepository, never()).findByIdForUpdate(anyLong());
    }

    @Test
    void updateList_ShouldRecordListUpdatedActivity() {
        UpdateListRequest request = UpdateListRequest.builder()
                .name("Renamed")
                .build();

        when(listRepository.findById(100L)).thenReturn(Optional.of(testList));
        when(listRepository.save(testList)).thenReturn(testList);

        listService.updateList(100L, request, 7L);

        verify(activityLogService).record(argThat(record ->
                record.type() == ActivityType.LIST_UPDATED
                        && record.board() == testBoard
                        && record.userId() == 7L));
    }

    @Test
    void updateList_WithInvalidId_ShouldThrowResourceNotFoundException() {
        UpdateListRequest request = UpdateListRequest.builder()
                .name("Renamed")
                .build();

        when(listRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> listService.updateList(99L, request, 1L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("List");

        verify(listRepository, never()).save(any());
    }

    // --- deleteList ---

    @Test
    void deleteList_ShouldDeleteAndCloseThePositionGap() {
        testList.setPosition(1);
        when(listRepository.findById(100L)).thenReturn(Optional.of(testList));
        when(boardRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(testBoard));

        Long boardId = listService.deleteList(100L, 1L);

        // The returned board id is what the @CacheEvict key is derived from.
        assertThat(boardId).isEqualTo(10L);
        verify(listRepository).delete(testList);
        verify(listRepository).decrementPositionsAfter(10L, 1);
    }

    @Test
    void deleteList_ShouldLockTheBoardRowBeforeDeleting() {
        when(listRepository.findById(100L)).thenReturn(Optional.of(testList));
        when(boardRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(testBoard));

        listService.deleteList(100L, 1L);

        InOrder inOrder = inOrder(boardRepository, listRepository);
        inOrder.verify(boardRepository).findByIdForUpdate(10L);
        inOrder.verify(listRepository).delete(testList);
    }

    @Test
    void deleteList_ShouldRecordListDeletedActivity() {
        when(listRepository.findById(100L)).thenReturn(Optional.of(testList));
        when(boardRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(testBoard));

        listService.deleteList(100L, 7L);

        verify(activityLogService).record(argThat(record ->
                record.type() == ActivityType.LIST_DELETED
                        && record.board() == testBoard
                        && record.userId() == 7L
                        && "To Do".equals(record.details().get("list_name"))));
    }

    @Test
    void deleteList_WithInvalidId_ShouldThrowResourceNotFoundException() {
        when(listRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> listService.deleteList(99L, 1L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("List");

        verify(listRepository, never()).delete(any());
    }

    // --- countAllLists ---

    @Test
    void countAllLists_ShouldDelegateToRepository() {
        when(listRepository.count()).thenReturn(42L);

        assertThat(listService.countAllLists()).isEqualTo(42L);
    }
}
