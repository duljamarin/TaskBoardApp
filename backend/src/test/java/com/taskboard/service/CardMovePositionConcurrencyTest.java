package com.taskboard.service;

import com.taskboard.model.dto.request.CardMoveDTO;
import com.taskboard.model.entity.Board;
import com.taskboard.model.entity.BoardList;
import com.taskboard.model.entity.Card;
import com.taskboard.model.entity.User;
import com.taskboard.repository.BoardRepository;
import com.taskboard.repository.CardRepository;
import com.taskboard.repository.ListRepository;
import com.taskboard.repository.UserRepository;
import com.taskboard.support.PostgresIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.cache.CacheManager;
import org.springframework.cache.support.NoOpCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Guards the card-position invariant against concurrent moves of the same card.
 *
 * <p>{@code moveCard} reads the card, then takes a pessimistic lock on the source and target lists.
 * The lock ordering prevents deadlock, but the card's list and position were read <em>before</em>
 * that wait. A competing move of the same card commits while this transaction is blocked, so the
 * shift arithmetic then ran against a list and position the card no longer had — and because
 * {@code sameList} was derived from the stale list id, a cross-list move could be processed as an
 * in-list reshuffle. Nothing detected it: the shifts are bulk {@code UPDATE}s that bypass
 * {@code @Version}, so every request returned 200 while a list was left holding several cards at
 * the same position.
 *
 * <p>The fix re-reads the card once the locks are held, and re-locks if it turns out to have moved
 * to a list this transaction does not hold.
 *
 * <p>Two things this test needs in order to mean anything. It must run on real Postgres, because
 * the invariant depends on {@code SELECT ... FOR UPDATE} genuinely blocking, which the H2 profile
 * does not reproduce. And it must not be {@code @Transactional}: the point is several independent
 * transactions competing, which one test-managed transaction would collapse into none.
 *
 * <p>The contention is repeated over several rounds rather than attempted once. A single round can
 * serialise by luck and pass against the broken code, which makes a one-shot version of this test
 * worse than no test at all.
 */
class CardMovePositionConcurrencyTest extends PostgresIntegrationTest {

    /**
     * {@code moveCard} is annotated {@code @CacheEvict}, and {@code spring.cache.type: none} does
     * not win against the {@code cacheManager} bean {@code RedisConfig} contributes — the evict
     * would otherwise try to reach a Redis that is not running here.
     */
    @TestConfiguration
    static class NoCaching {
        @Bean
        @Primary
        CacheManager testCacheManager() {
            return new NoOpCacheManager();
        }
    }

    private static final int MOVERS = 8;
    private static final int CARDS = 8;
    private static final int ROUNDS = 6;

    @Autowired
    private CardMovementService cardMovementService;

    @Autowired
    private BoardRepository boardRepository;

    @Autowired
    private ListRepository listRepository;

    @Autowired
    private CardRepository cardRepository;

    @Autowired
    private UserRepository userRepository;

    @Test
    @DisplayName("concurrent moves of one card leave every list's positions unique and contiguous")
    void concurrentMovesOfSameCard_ShouldPreservePositionInvariant() throws Exception {
        User mover = newUser();

        for (int round = 1; round <= ROUNDS; round++) {
            Board board = boardRepository.save(Board.builder()
                    .name("Race board " + System.nanoTime())
                    .archived(false)
                    .build());
            BoardList todo = listRepository.save(BoardList.builder()
                    .name("To Do").board(board).position(0).build());
            BoardList doing = listRepository.save(BoardList.builder()
                    .name("Doing").board(board).position(1).build());

            // Seeded one at a time so each round starts from a provably clean state.
            List<Card> seeded = new ArrayList<>();
            for (int i = 0; i < CARDS; i++) {
                seeded.add(cardRepository.save(Card.builder()
                        .title("Card " + i).list(todo).position(i).build()));
            }
            assertThat(positionsIn(todo))
                    .as("round %d must start contiguous", round)
                    .containsExactlyElementsOf(IntStream.range(0, CARDS).boxed().toList());

            List<String> outcomes = moveSameCardConcurrently(seeded.getFirst().getId(), todo, doing, mover);

            List<Integer> todoPositions = positionsIn(todo);
            List<Integer> doingPositions = positionsIn(doing);
            System.out.printf("round %d: outcomes=%s | To Do=%s Doing=%s%n",
                    round, outcomes, todoPositions, doingPositions);

            assertPositionsSane(round, "To Do", todoPositions);
            assertPositionsSane(round, "Doing", doingPositions);
            assertThat(todoPositions.size() + doingPositions.size())
                    .as("round %d: no card may be lost or duplicated by a move", round)
                    .isEqualTo(CARDS);
        }
    }

    /**
     * Releases {@value #MOVERS} threads at once, all moving the same card to position 0 and
     * alternating target list, and returns what each one made of it.
     */
    private List<String> moveSameCardConcurrently(Long cardId, BoardList todo, BoardList doing, User mover)
            throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<Callable<String>> moves = new ArrayList<>();
        for (int i = 0; i < MOVERS; i++) {
            Long targetListId = (i % 2 == 0) ? doing.getId() : todo.getId();
            moves.add(() -> {
                start.await();
                try {
                    cardMovementService.moveCard(cardId, new CardMoveDTO(targetListId, 0), mover.getId());
                    return "ok";
                } catch (RuntimeException e) {
                    // Losing the race is a legitimate outcome; corrupting positions is not.
                    Throwable root = e;
                    while (root.getCause() != null) root = root.getCause();
                    return e.getClass().getSimpleName() + "(" + root.getMessage() + ")";
                }
            });
        }

        ExecutorService pool = Executors.newFixedThreadPool(MOVERS);
        try {
            List<Future<String>> futures = new ArrayList<>();
            for (Callable<String> move : moves) {
                futures.add(pool.submit(move));
            }
            start.countDown();

            List<String> outcomes = new ArrayList<>();
            for (Future<String> f : futures) {
                outcomes.add(f.get(60, TimeUnit.SECONDS));
            }
            return outcomes;
        } finally {
            pool.shutdownNow();
            assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        }
    }

    /**
     * Positions in a list must be a permutation of {@code 0..n-1}. Both halves matter: the bug
     * produced duplicates, and a shift applied over the wrong range produces gaps.
     */
    private void assertPositionsSane(int round, String listName, List<Integer> positions) {
        assertThat(positions)
                .as("round %d: positions in '%s' must be unique", round, listName)
                .doesNotHaveDuplicates();
        assertThat(positions)
                .as("round %d: positions in '%s' must be contiguous from 0", round, listName)
                .containsExactlyElementsOf(IntStream.range(0, positions.size()).boxed().toList());
    }

    private List<Integer> positionsIn(BoardList list) {
        return cardRepository.findAll().stream()
                .filter(c -> c.getList() != null && c.getList().getId().equals(list.getId()))
                .map(Card::getPosition)
                .sorted()
                .toList();
    }

    private User newUser() {
        String username = "mover-" + System.nanoTime();
        return userRepository.save(User.builder()
                .username(username)
                .email(username + "@example.com")
                .password("x")
                .fullName("Mover")
                .active(true)
                .build());
    }
}
