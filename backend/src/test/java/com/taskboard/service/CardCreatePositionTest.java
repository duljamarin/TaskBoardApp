package com.taskboard.service;

import com.taskboard.model.dto.request.CreateCardRequest;
import com.taskboard.model.dto.response.CardDTO;
import com.taskboard.model.entity.Board;
import com.taskboard.model.entity.BoardList;
import com.taskboard.model.entity.Card;
import com.taskboard.model.entity.User;
import com.taskboard.repository.BoardRepository;
import com.taskboard.repository.CardRepository;
import com.taskboard.repository.ListRepository;
import com.taskboard.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.cache.CacheManager;
import org.springframework.cache.support.NoOpCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Covers inserting a card at an explicit position, which had no test at all.
 *
 * <p>{@code CardRepository.incrementPositionsFrom} is
 * {@code @Modifying(clearAutomatically = true)}: it clears the persistence context so entities
 * loaded earlier cannot flush their stale positions back over the shift. That also detaches them,
 * and unsets the session on {@code BoardList.board}'s uninitialized LAZY proxy. {@code CardService}
 * read the list before the shift and then navigated {@code card.getBoard()} after it — through
 * {@code Card.getBoard()}, which delegates to {@code list.getBoard()} — so every create with a
 * non-null position failed with {@code LazyInitializationException} once the positions had already
 * been shifted. The fix reads the list after the shift instead.
 *
 * <p>The flush-and-clear in {@link #detachAll()} is what makes this meaningful. Without it the list
 * written during setup is still managed and holds a real {@code Board} instance rather than a
 * proxy, so the clear leaves something initialized behind and the failure does not reproduce.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class CardCreatePositionTest {

    /**
     * {@code spring.cache.type: none} is not enough — {@code RedisConfig} contributes its own
     * {@code cacheManager}, which wins, and {@code createCard}'s {@code @CacheEvict} would then try
     * to reach a Redis that is not running. Same device as {@code BoardFetchQueryCountTest}.
     */
    @TestConfiguration
    static class NoCaching {
        @Bean
        @Primary
        CacheManager testCacheManager() {
            return new NoOpCacheManager();
        }
    }

    @Autowired
    private CardService cardService;

    @Autowired
    private BoardRepository boardRepository;

    @Autowired
    private ListRepository listRepository;

    @Autowired
    private CardRepository cardRepository;

    @Autowired
    private UserRepository userRepository;

    @PersistenceContext
    private EntityManager entityManager;

    @Test
    @DisplayName("createCard at an explicit position returns a fully populated DTO")
    void createCard_AtExplicitPosition_ShouldReturnDtoWithBoardId() {
        BoardList list = newListWithCards(3);
        Long creatorId = newUser("creator").getId();
        // Read while the list is still managed: after detachAll its own board is an uninitialized
        // proxy, so the test would hit the very failure it is here to assert against.
        Long boardId = list.getBoard().getId();
        detachAll();

        CardDTO created = cardService.createCard(CreateCardRequest.builder()
                .title("Inserted")
                .listId(list.getId())
                .position(1)
                .build(), creatorId);

        // boardId is the one the @CacheEvict key is derived from, and reading it is what used to
        // throw: it is resolved by navigating the list's board association after the shift.
        assertThat(created.boardId()).isEqualTo(boardId);
        assertThat(created.listId()).isEqualTo(list.getId());
        assertThat(created.listName()).isEqualTo(list.getName());
        assertThat(created.position()).isEqualTo(1);
    }

    @Test
    @DisplayName("createCard at an explicit position shifts the cards at and after it")
    void createCard_AtExplicitPosition_ShouldShiftFollowingCards() {
        BoardList list = newListWithCards(3);
        Long creatorId = newUser("shift-creator").getId();
        detachAll();

        cardService.createCard(CreateCardRequest.builder()
                .title("Inserted")
                .listId(list.getId())
                .position(1)
                .build(), creatorId);

        entityManager.flush();
        entityManager.clear();

        assertThat(titlesInPositionOrder(list))
                .containsExactly("Card 0", "Inserted", "Card 1", "Card 2");
    }

    @Test
    @DisplayName("createCard without a position appends to the end of the list")
    void createCard_WithoutPosition_ShouldAppend() {
        BoardList list = newListWithCards(3);
        Long creatorId = newUser("append-creator").getId();
        Long boardId = list.getBoard().getId();
        detachAll();

        CardDTO created = cardService.createCard(CreateCardRequest.builder()
                .title("Appended")
                .listId(list.getId())
                .build(), creatorId);

        assertThat(created.position()).isEqualTo(3);
        assertThat(created.boardId()).isEqualTo(boardId);

        entityManager.flush();
        entityManager.clear();

        assertThat(titlesInPositionOrder(list))
                .containsExactly("Card 0", "Card 1", "Card 2", "Appended");
    }

    @Test
    @DisplayName("createCard clamps a position past the end so positions stay contiguous")
    void createCard_WithPositionPastEnd_ShouldClampToEnd() {
        BoardList list = newListWithCards(2);
        Long creatorId = newUser("clamp-creator").getId();
        detachAll();

        CardDTO created = cardService.createCard(CreateCardRequest.builder()
                .title("Clamped")
                .listId(list.getId())
                .position(99)
                .build(), creatorId);

        assertThat(created.position()).isEqualTo(2);

        entityManager.flush();
        entityManager.clear();

        assertThat(titlesInPositionOrder(list))
                .containsExactly("Card 0", "Card 1", "Clamped");
    }

    /**
     * Forces the next read of anything written during setup to go to the database, so associations
     * come back as uninitialized proxies exactly as they would in a fresh request.
     */
    private void detachAll() {
        entityManager.flush();
        entityManager.clear();
    }

    private List<String> titlesInPositionOrder(BoardList list) {
        return cardRepository.findByListIdWithDetails(list.getId()).stream()
                .sorted(Comparator.comparing(Card::getPosition))
                .map(Card::getTitle)
                .toList();
    }

    private BoardList newListWithCards(int cardCount) {
        Board board = boardRepository.save(Board.builder()
                .name("Board " + System.nanoTime())
                .archived(false)
                .build());

        BoardList list = listRepository.save(BoardList.builder()
                .name("To Do")
                .board(board)
                .position(0)
                .build());

        for (int i = 0; i < cardCount; i++) {
            cardRepository.save(Card.builder()
                    .title("Card " + i)
                    .list(list)
                    .position(i)
                    .build());
        }

        return list;
    }

    private User newUser(String username) {
        return userRepository.save(User.builder()
                .username(username)
                .email(username + "@example.com")
                .password("x")
                .fullName("User " + username)
                .active(true)
                .build());
    }
}
