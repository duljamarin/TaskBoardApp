package com.taskboard.config;

import com.taskboard.model.dto.response.BoardDTO;
import com.taskboard.model.dto.response.CommentDTO;
import com.taskboard.model.dto.response.ListDTO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.serializer.RedisSerializer;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Round-trips the cache value serializer over the shapes actually stored in Redis.
 *
 * <p>Guards against the failure mode where a value serializes fine but cannot be read back, which
 * surfaces only on the *second* request (cache hit) as a 500.
 */
class RedisCacheSerializationTest {

    private final RedisSerializer<Object> serializer = RedisConfig.cacheValueSerializer();

    @Test
    @DisplayName("empty comment list survives a round trip")
    void emptyCommentList() {
        assertThat(roundTrip(List.of())).isEqualTo(List.of());
    }

    @Test
    @DisplayName("comment list survives a round trip")
    void commentList() {
        List<CommentDTO> comments = List.of(CommentDTO.builder()
                .id(1L)
                .cardId(44L)
                .authorId(7L)
                .authorUsername("admin")
                .content("hello")
                .edited(false)
                .createdAt(LocalDateTime.of(2026, 11, 7, 5, 41))
                .build());

        assertThat(roundTrip(comments)).isEqualTo(comments);
    }

    @Test
    @DisplayName("board with nested lists survives a round trip")
    void board() {
        BoardDTO board = board(1L);
        assertThat(roundTrip(board)).isEqualTo(board);
    }

    @Test
    @DisplayName("board list survives a round trip")
    void boardList() {
        List<BoardDTO> boards = List.of(board(1L), board(2L));
        assertThat(roundTrip(boards)).isEqualTo(boards);
    }

    private static BoardDTO board(Long id) {
        return BoardDTO.builder()
                .id(id)
                .name("Board " + id)
                .ownerId(7L)
                .ownerUsername("admin")
                .archived(false)
                .lists(List.of(ListDTO.builder()
                        .id(id * 10)
                        .boardId(id)
                        .name("To Do")
                        .position(0)
                        .cards(List.of())
                        .build()))
                .createdAt(LocalDateTime.of(2026, 11, 7, 5, 41))
                .build();
    }

    private Object roundTrip(Object value) {
        return serializer.deserialize(serializer.serialize(value));
    }
}
