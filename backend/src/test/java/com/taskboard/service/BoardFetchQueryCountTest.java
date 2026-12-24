package com.taskboard.service;

import com.taskboard.model.dto.response.BoardDTO;
import com.taskboard.model.entity.Board;
import com.taskboard.model.entity.BoardList;
import com.taskboard.model.entity.BoardMember;
import com.taskboard.model.entity.BoardMemberRole;
import com.taskboard.model.entity.Card;
import com.taskboard.model.entity.Label;
import com.taskboard.model.entity.User;
import com.taskboard.repository.BoardMemberRepository;
import com.taskboard.repository.BoardRepository;
import com.taskboard.repository.CardRepository;
import com.taskboard.repository.LabelRepository;
import com.taskboard.repository.ListRepository;
import com.taskboard.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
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

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins down that reading boards costs a fixed number of queries rather than a number that grows
 * with the cards on them.
 *
 * <p>{@code CardDTO.from} reads a card's assignee and its labels, both lazy. The board-listing path
 * warmed neither, so those were fetched per batch of cards during DTO conversion —
 * {@code default_batch_fetch_size: 20} softened it but did not remove it.
 *
 * <p>The assertion is deliberately "the count does not change when the data grows", not an exact
 * number: exact statement counts shift between Hibernate patch releases, whereas independence from
 * row count is the property actually worth protecting.
 *
 * <p>The two sizes must straddle {@code default_batch_fetch_size} (20). Batch fetching already
 * collapses the lazy loads into {@code ceil(n / 20)} queries, so comparing two sizes that both fit
 * in a single batch passes whether or not the warming query exists — an earlier version of this
 * test compared 4 cards with 16 and was therefore vacuous.
 */
@SpringBootTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@ActiveProfiles("test")
@Transactional
class BoardFetchQueryCountTest {

    /**
     * Caching has to be genuinely off for these counts to mean anything, and
     * {@code spring.cache.type: none} does not achieve that: {@code RedisConfig} contributes its own
     * {@code cacheManager} bean, which wins, so a {@code @Cacheable} call tries to reach Redis.
     * A no-op manager makes every call execute, which is what the measurement needs — a real cache
     * would make the second, larger run a hit and report zero queries.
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
    private BoardService boardService;

    @Autowired
    private BoardRepository boardRepository;

    @Autowired
    private ListRepository listRepository;

    @Autowired
    private CardRepository cardRepository;

    @Autowired
    private LabelRepository labelRepository;

    @Autowired
    private BoardMemberRepository boardMemberRepository;

    @Autowired
    private UserRepository userRepository;

    @PersistenceContext
    private EntityManager entityManager;

    @Test
    @DisplayName("getAllBoards issues the same number of queries below and above the batch-fetch boundary")
    void getAllBoards_QueryCount_ShouldNotGrowWithCardCount() {
        User viewer = newUser("viewer");
        long withFewCards = queriesToListBoardsFor(viewer, 5);
        long withManyCards = queriesToListBoardsFor(viewer, 60);

        assertThat(withManyCards)
                .as("query count must not scale with the number of cards (%d vs %d)",
                        withFewCards, withManyCards)
                .isEqualTo(withFewCards);
    }

    @Test
    @DisplayName("getBoardById issues the same number of queries below and above the batch-fetch boundary")
    void getBoardById_QueryCount_ShouldNotGrowWithCardCount() {
        long withFewCards = queriesToReadBoard(5);
        long withManyCards = queriesToReadBoard(60);

        assertThat(withManyCards)
                .as("query count must not scale with the number of cards (%d vs %d)",
                        withFewCards, withManyCards)
                .isEqualTo(withFewCards);
    }

    /**
     * Builds a board with {@code cardCount} cards, each labelled and assigned, then counts the
     * statements {@code getAllBoards} issues for it.
     */
    private long queriesToListBoardsFor(User viewer, int cardCount) {
        Board board = newBoardWithCards(cardCount);
        boardMemberRepository.save(BoardMember.builder()
                .board(board)
                .user(viewer)
                .role(BoardMemberRole.MEMBER)
                .build());

        return countQueries(() -> {
            List<BoardDTO> boards = boardService.getAllBoards(viewer.getId(), false);
            assertThat(boards).isNotEmpty();
        });
    }

    private long queriesToReadBoard(int cardCount) {
        Board board = newBoardWithCards(cardCount);
        return countQueries(() -> {
            BoardDTO dto = boardService.getBoardById(board.getId());
            assertThat(dto).isNotNull();
        });
    }

    /**
     * Statements issued while running {@code work}.
     *
     * <p>The flush-and-clear before measuring is essential: without it the entities just written are
     * still managed, so the lazy associations resolve from the persistence context and no query is
     * issued regardless of how the repository fetches.
     */
    private long countQueries(Runnable work) {
        entityManager.flush();
        entityManager.clear();

        Statistics statistics = entityManager.getEntityManagerFactory()
                .unwrap(SessionFactory.class)
                .getStatistics();
        long before = statistics.getPrepareStatementCount();

        work.run();

        return statistics.getPrepareStatementCount() - before;
    }

    private Board newBoardWithCards(int cardCount) {
        Board board = boardRepository.save(Board.builder()
                .name("Board " + System.nanoTime())
                .archived(false)
                .build());

        BoardList list = listRepository.save(BoardList.builder()
                .name("To Do")
                .board(board)
                .position(0)
                .build());

        Label label = labelRepository.save(Label.builder()
                .name("label-" + System.nanoTime())
                .color("#3498db")
                .board(board)
                .build());

        // One assignee shared by every card, deliberately. A distinct assignee per card would make
        // the count grow regardless of this fix, because User.roles is FetchType.EAGER: each new
        // assignee pulls its roles, batched in groups of 20. That is a separate issue — this test
        // isolates the per-card collection the warming query is responsible for.
        User assignee = newUser("assignee-" + System.nanoTime());

        for (int i = 0; i < cardCount; i++) {
            Card card = Card.builder()
                    .title("Card " + i)
                    .list(list)
                    .position(i)
                    .assignedTo(assignee)
                    .build();
            card.getLabels().add(label);
            cardRepository.save(card);
        }

        return board;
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
