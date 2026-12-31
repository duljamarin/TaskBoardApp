package com.taskboard.service;

import com.taskboard.model.dto.response.UserSummaryDTO;
import com.taskboard.repository.UserRepository;
import com.taskboard.repository.UserRepository.UserSummaryProjection;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit coverage for the assignment-picker lookup.
 *
 * <p>Complements {@code UserSummaryProjectionTest}, which runs against a real Spring context to
 * prove the query is a projection and costs a fixed number of statements. This class covers the
 * service's own contribution: which repository method it reaches for and how a projection row
 * becomes a {@link UserSummaryDTO}.
 */
@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock
    private UserRepository userRepository;

    @InjectMocks
    private UserService userService;

    @Test
    void listActiveUsers_ShouldMapProjectionsToSummaries() {
        when(userRepository.findActiveSummaries()).thenReturn(List.of(
                new StubSummary(1L, "alice", "Alice Anderson"),
                new StubSummary(2L, "bob", "Bob Brown")));

        List<UserSummaryDTO> result = userService.listActiveUsers();

        assertThat(result).hasSize(2);
        assertThat(result.getFirst()).satisfies(summary -> {
            assertThat(summary.id()).isEqualTo(1L);
            assertThat(summary.username()).isEqualTo("alice");
            assertThat(summary.fullName()).isEqualTo("Alice Anderson");
        });
    }

    @Test
    void listActiveUsers_ShouldPreserveTheRepositoryOrdering() {
        when(userRepository.findActiveSummaries()).thenReturn(List.of(
                new StubSummary(1L, "alice", "Alice Anderson"),
                new StubSummary(2L, "bob", "Bob Brown"),
                new StubSummary(3L, "carol", "Carol Clark")));

        // The query already orders by username; the service must not reshuffle it.
        assertThat(userService.listActiveUsers())
                .extracting(UserSummaryDTO::username)
                .containsExactly("alice", "bob", "carol");
    }

    @Test
    void listActiveUsers_WithNoActiveUsers_ShouldReturnEmptyList() {
        when(userRepository.findActiveSummaries()).thenReturn(List.of());

        assertThat(userService.listActiveUsers()).isEmpty();
    }

    @Test
    void listActiveUsers_WithoutFullName_ShouldCarryTheNullThrough() {
        when(userRepository.findActiveSummaries())
                .thenReturn(List.of(new StubSummary(1L, "alice", null)));

        // fullName is optional on the entity, so the picker has to cope with it being absent.
        assertThat(userService.listActiveUsers().getFirst().fullName()).isNull();
    }

    /**
     * The picker is the one user view handed to every authenticated caller, so it must come from
     * the narrow projection rather than a full entity load that would expose email, roles and
     * status.
     */
    @Test
    void listActiveUsers_ShouldReadThroughTheProjectionQueryOnly() {
        when(userRepository.findActiveSummaries()).thenReturn(List.of());

        userService.listActiveUsers();

        verify(userRepository).findActiveSummaries();
        verify(userRepository, never()).findAll();
        verify(userRepository, never()).findAllWithRoles();
    }

    /** Stands in for the Spring Data projection proxy without a container. */
    private record StubSummary(Long id, String username, String fullName)
            implements UserSummaryProjection {

        @Override
        public Long getId() {
            return id;
        }

        @Override
        public String getUsername() {
            return username;
        }

        @Override
        public String getFullName() {
            return fullName;
        }
    }
}
