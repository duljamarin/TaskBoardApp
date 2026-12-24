package com.taskboard.service;

import com.taskboard.exception.ConflictException;
import com.taskboard.exception.ResourceNotFoundException;
import com.taskboard.model.dto.response.BoardMemberDTO;
import com.taskboard.model.entity.Board;
import com.taskboard.model.entity.BoardMember;
import com.taskboard.model.entity.BoardMemberRole;
import com.taskboard.model.entity.User;
import com.taskboard.repository.BoardMemberRepository;
import com.taskboard.repository.BoardRepository;
import com.taskboard.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Board membership management.
 *
 * <p>The OWNER row is immutable here: it can be neither granted nor revoked nor overwritten.
 * Membership management is an owner-only operation (see {@code BoardMemberController}), and
 * allowing the role to be handed out would let any caller who can reach these methods promote
 * themselves and then remove the real owner.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BoardMemberService {

    private final BoardMemberRepository boardMemberRepository;
    private final BoardRepository boardRepository;
    private final UserRepository userRepository;

    @Transactional(readOnly = true)
    public List<BoardMemberDTO> getMembers(Long boardId) {
        return boardMemberRepository.findByBoardIdWithUser(boardId).stream()
                .sorted(BoardMember.MOST_PRIVILEGED_FIRST)
                .map(BoardMemberDTO::from)
                .toList();
    }

    /**
     * Add a member, or change the role of an existing one.
     *
     * <p>Evicts this board's cache entry: {@code BoardDTO} carries the member list, so a cached
     * board would otherwise keep serving the membership as it was before this call. The per-user
     * summaries go too, since membership decides whose list the board appears in.
     *
     * @throws ConflictException if {@code role} is OWNER, or if the target is the current owner
     */
    @Caching(evict = {
            @CacheEvict(value = "boards", key = "#boardId"),
            @CacheEvict(value = "boardSummaries", allEntries = true)
    })
    @Transactional
    public BoardMemberDTO addMember(Long boardId, Long userId, BoardMemberRole role) {
        if (role == BoardMemberRole.OWNER) {
            throw new ConflictException(
                    "Ownership cannot be granted here; transfer the board instead");
        }

        Board board = boardRepository.findByIdAndArchivedFalse(boardId)
                .orElseThrow(() -> new ResourceNotFoundException("Board", "id", boardId));
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", userId));

        BoardMember member = boardMemberRepository.findByBoardIdAndUserId(boardId, userId)
                .map(existing -> {
                    if (existing.getRole() == BoardMemberRole.OWNER) {
                        throw new ConflictException("The board owner's role cannot be changed");
                    }
                    existing.setRole(role);
                    return existing;
                })
                .orElseGet(() -> BoardMember.builder()
                        .board(board)
                        .user(user)
                        .role(role)
                        .build());

        member = boardMemberRepository.save(member);
        log.info("Added/updated member {} on board {} with role {}", user.getUsername(), boardId, role);
        return BoardMemberDTO.from(member);
    }

    /**
     * Remove a member. Evicts for the reason given on
     * {@link #addMember(Long, Long, BoardMemberRole)}.
     */
    @Caching(evict = {
            @CacheEvict(value = "boards", key = "#boardId"),
            @CacheEvict(value = "boardSummaries", allEntries = true)
    })
    @Transactional
    public void removeMember(Long boardId, Long userId) {
        BoardMember member = boardMemberRepository.findByBoardIdAndUserId(boardId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("BoardMember", "userId", userId));

        if (member.getRole() == BoardMemberRole.OWNER) {
            throw new ConflictException("Cannot remove the board owner");
        }

        boardMemberRepository.delete(member);
        log.info("Removed member {} from board {}", userId, boardId);
    }
}
