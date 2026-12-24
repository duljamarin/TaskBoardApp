package com.taskboard.repository;

import com.taskboard.model.entity.Board;
import com.taskboard.model.entity.User;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.hibernate.Hibernate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class BoardRepositoryTest {

    @Autowired
    private BoardRepository boardRepository;

    @Autowired
    private UserRepository userRepository;

    @PersistenceContext
    private EntityManager entityManager;

    @Test
    void findAllByArchivedFalseWithLists_ShouldReturnOnlyNonArchivedBoards() {
        // Given
        Board activeBoard = Board.builder()
                .name("Active Board")
                .archived(false)
                .build();
        Board archivedBoard = Board.builder()
                .name("Archived Board")
                .archived(true)
                .build();

        boardRepository.save(activeBoard);
        boardRepository.save(archivedBoard);

        // When
        List<Board> result = boardRepository.findAllByArchivedFalseWithLists();

        // Then
        assertThat(result).hasSize(1);
        assertThat(result.get(0).getName()).isEqualTo("Active Board");
    }

    @Test
    void findByIdAndArchivedFalse_WithArchivedBoard_ShouldReturnEmpty() {
        // Given
        Board archivedBoard = Board.builder()
                .name("Archived Board")
                .archived(true)
                .build();
        archivedBoard = boardRepository.save(archivedBoard);

        // When
        Optional<Board> result = boardRepository.findByIdAndArchivedFalse(archivedBoard.getId());

        // Then
        assertThat(result).isEmpty();
    }

    /**
     * The board queries join-fetch the owner because {@code BoardDTO} reads its username; without
     * the fetch that costs a select per distinct owner.
     *
     * <p>The flush-and-clear is what gives the assertion teeth: the owner saved above is otherwise
     * already in the persistence context, so {@code isInitialized} would hold even with no fetch
     * join at all.
     */
    @Test
    void findAllByArchivedFalseWithLists_ShouldFetchOwnerEagerly() {
        User owner = userRepository.save(User.builder()
                .username("owner-eager")
                .email("owner-eager@example.com")
                .password("x")
                .fullName("Owner Eager")
                .active(true)
                .build());
        boardRepository.save(Board.builder()
                .name("Owned Board")
                .owner(owner)
                .archived(false)
                .build());

        entityManager.flush();
        entityManager.clear();

        List<Board> result = boardRepository.findAllByArchivedFalseWithLists();

        assertThat(result).hasSize(1);
        assertThat(Hibernate.isInitialized(result.get(0).getOwner()))
                .as("owner must arrive initialised, not as a lazy proxy")
                .isTrue();
        assertThat(result.get(0).getOwner().getUsername()).isEqualTo("owner-eager");
    }

    /**
     * {@code owner_id} is nullable, so the fetch has to be a LEFT join — an inner join would drop
     * ownerless boards from every board listing.
     */
    @Test
    void findAllByArchivedFalseWithLists_ShouldStillReturnBoardsWithoutOwner() {
        boardRepository.save(Board.builder()
                .name("Ownerless Board")
                .archived(false)
                .build());

        entityManager.flush();
        entityManager.clear();

        List<Board> result = boardRepository.findAllByArchivedFalseWithLists();

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getName()).isEqualTo("Ownerless Board");
        assertThat(result.get(0).getOwner()).isNull();
    }

    @Test
    void save_ShouldPersistBoard() {
        // Given
        Board board = Board.builder()
                .name("Test Board")
                .description("Test Description")
                .color("#3498db")
                .archived(false)
                .build();

        // When
        Board savedBoard = boardRepository.save(board);

        // Then
        assertThat(savedBoard.getId()).isNotNull();
        assertThat(savedBoard.getName()).isEqualTo("Test Board");
    }
}

