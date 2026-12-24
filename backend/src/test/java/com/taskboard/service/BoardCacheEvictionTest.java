package com.taskboard.service;

import com.taskboard.model.dto.request.UpdateCardRequest;
import com.taskboard.model.entity.Board;
import com.taskboard.model.entity.BoardList;
import com.taskboard.model.entity.Card;
import com.taskboard.model.entity.User;
import com.taskboard.repository.BoardRepository;
import com.taskboard.repository.CardRepository;
import com.taskboard.repository.ListRepository;
import com.taskboard.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.cache.CacheManager;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Guards the invariant that the board cache split introduced.
 *
 * <p>Writes used to evict {@code boards} with {@code allEntries = true}, which made invalidation
 * impossible to get wrong — and threw away every other board's cached detail on every keystroke.
 * Now each write names the one board it touched, so correctness depends on each write path
 * deriving the right id. These tests pin that down: a write to one board must leave another
 * board's entry warm, which also proves the {@code #result.boardId()} SpEL actually resolves.
 *
 * <p>Two deliberate limitations, so nobody reads more into a green run than it earns:
 * {@link ConcurrentMapCacheManager} is not transaction-aware, so this proves <em>which</em> key is
 * evicted, not <em>when</em> — under Redis the eviction lands after commit. And it exercises no
 * Redis key serialization; {@code RedisCacheSerializationTest} covers that separately.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class BoardCacheEvictionTest {

    /**
     * The production {@code RedisConfig} contributes its own {@code cacheManager} bean, so setting
     * {@code spring.cache.type} would not displace it. This overrides the bean itself, which is the
     * only way to get a working cache in a test that must not reach Redis.
     */
    @TestConfiguration
    static class CacheOverride {
        @Bean
        @Primary
        CacheManager testCacheManager() {
            return new ConcurrentMapCacheManager("boards", "boardSummaries", "comments");
        }
    }

    @Autowired
    private BoardService boardService;

    @Autowired
    private CardService cardService;

    @Autowired
    private CacheManager cacheManager;

    @Autowired
    private BoardRepository boardRepository;

    @Autowired
    private ListRepository listRepository;

    @Autowired
    private CardRepository cardRepository;

    @Autowired
    private UserRepository userRepository;

    private Long boardWithCardId;
    private Long untouchedBoardId;
    private Long cardId;
    private Long actingUserId;

    @BeforeEach
    void setUp() {
        cacheManager.getCacheNames()
                .forEach(name -> cacheManager.getCache(name).clear());

        User actor = userRepository.save(User.builder()
                .username("cache-actor")
                .email("cache-actor@example.com")
                .password("x")
                .fullName("Cache Actor")
                .active(true)
                .build());
        actingUserId = actor.getId();

        Board boardWithCard = boardRepository.save(Board.builder()
                .name("Board With Card")
                .archived(false)
                .build());
        boardWithCardId = boardWithCard.getId();

        BoardList list = listRepository.save(BoardList.builder()
                .name("To Do")
                .board(boardWithCard)
                .position(0)
                .build());

        Card card = cardRepository.save(Card.builder()
                .title("Original title")
                .list(list)
                .position(0)
                .build());
        cardId = card.getId();

        untouchedBoardId = boardRepository.save(Board.builder()
                .name("Untouched Board")
                .archived(false)
                .build())
                .getId();
    }

    @Test
    @DisplayName("updating a card evicts only its own board, leaving other boards cached")
    void updateCard_ShouldEvictOnlyItsOwnBoard() {
        boardService.getBoardById(boardWithCardId);
        boardService.getBoardById(untouchedBoardId);

        assertThat(cacheManager.getCache("boards").get(boardWithCardId)).isNotNull();
        assertThat(cacheManager.getCache("boards").get(untouchedBoardId)).isNotNull();

        cardService.updateCard(cardId, UpdateCardRequest.builder()
                .title("Renamed")
                .build(), actingUserId);

        assertThat(cacheManager.getCache("boards").get(boardWithCardId))
                .as("the card's own board must be evicted")
                .isNull();
        assertThat(cacheManager.getCache("boards").get(untouchedBoardId))
                .as("an unrelated board must survive — this is the whole point of the split")
                .isNotNull();
    }

    @Test
    @DisplayName("deleting a card evicts its board and its comment thread")
    void deleteCard_ShouldEvictItsBoardAndCommentThread() {
        boardService.getBoardById(boardWithCardId);
        boardService.getBoardById(untouchedBoardId);
        cacheManager.getCache("comments").put(cardId, java.util.List.of());

        cardService.deleteCard(cardId, actingUserId);

        assertThat(cacheManager.getCache("boards").get(boardWithCardId)).isNull();
        assertThat(cacheManager.getCache("boards").get(untouchedBoardId)).isNotNull();
        assertThat(cacheManager.getCache("comments").get(cardId))
                .as("a deleted card's thread must not linger in the cache")
                .isNull();
    }

    @Test
    @DisplayName("a card write clears the per-user board lists, which cannot be targeted precisely")
    void cardWrite_ShouldFlushBoardSummaries() {
        boardService.getAllBoards(actingUserId, true);
        assertThat(cacheManager.getCache("boardSummaries").get("user:" + actingUserId + ":elevated:true"))
                .isNotNull();

        cardService.updateCard(cardId, UpdateCardRequest.builder()
                .title("Renamed again")
                .build(), actingUserId);

        assertThat(cacheManager.getCache("boardSummaries").get("user:" + actingUserId + ":elevated:true"))
                .as("summaries take an allEntries flush; elevated entries span every board")
                .isNull();
    }
}
