package com.taskboard.service;

import com.taskboard.model.dto.response.UserSummaryDTO;
import com.taskboard.model.entity.Role;
import com.taskboard.model.entity.User;
import com.taskboard.repository.RoleRepository;
import com.taskboard.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins down that the assignment-picker query really is a projection.
 *
 * <p>{@code findActiveSummaries} returns a {@code UserSummaryProjection} but used to select
 * {@code SELECT u}, so Spring Data loaded full {@code User} entities — and with them the EAGER
 * {@code roles} collection, one select per user — only to wrap each in a projection proxy. That is
 * the opposite of what the method exists to do, and nothing caught it because the return type and
 * every value it produced were still correct.
 *
 * <p>The guard is a statement count that does not grow with the number of users, rather than an
 * exact number: what matters is that reading the picker costs one query instead of one per user.
 */
@SpringBootTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@ActiveProfiles("test")
@Transactional
class UserSummaryProjectionTest {

    @Autowired
    private UserService userService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RoleRepository roleRepository;

    @PersistenceContext
    private EntityManager entityManager;

    @Test
    @DisplayName("listActiveUsers binds every projected column")
    void listActiveUsers_ShouldBindProjectionColumns() {
        newUser("picker-visible", true);
        entityManager.flush();
        entityManager.clear();

        List<UserSummaryDTO> summaries = userService.listActiveUsers();

        assertThat(summaries)
                .filteredOn(s -> "picker-visible".equals(s.username()))
                .singleElement()
                .satisfies(s -> {
                    assertThat(s.id()).isNotNull();
                    assertThat(s.fullName()).isEqualTo("User picker-visible");
                });
    }

    @Test
    @DisplayName("listActiveUsers excludes deactivated accounts")
    void listActiveUsers_ShouldExcludeInactive() {
        newUser("picker-active", true);
        newUser("picker-inactive", false);
        entityManager.flush();
        entityManager.clear();

        assertThat(userService.listActiveUsers())
                .extracting(UserSummaryDTO::username)
                .contains("picker-active")
                .doesNotContain("picker-inactive");
    }

    @Test
    @DisplayName("listActiveUsers issues the same number of queries however many users have roles")
    void listActiveUsers_QueryCount_ShouldNotGrowWithUserCount() {
        long withFewUsers = queriesToListActiveUsers(2);
        long withManyUsers = queriesToListActiveUsers(20);

        assertThat(withManyUsers)
                .as("selecting the entity pulls the EAGER roles per user (%d vs %d)",
                        withFewUsers, withManyUsers)
                .isEqualTo(withFewUsers);
    }

    /**
     * Adds {@code count} role-bearing active users, then counts the statements the picker issues.
     *
     * <p>The users must actually have roles: an entity-returning query only betrays itself through
     * the extra selects for {@code User.roles}, and a user with none produces no such select.
     */
    private long queriesToListActiveUsers(int count) {
        // Reused across invocations: `roles.name` is unique, so saving a fresh one per call would
        // fail the second time.
        Role role = roleRepository.findByName(Role.RoleName.ROLE_USER)
                .orElseGet(() -> roleRepository.save(Role.builder()
                        .name(Role.RoleName.ROLE_USER)
                        .build()));

        for (int i = 0; i < count; i++) {
            User user = newUser("picker-" + System.nanoTime(), true);
            // A mutable set: Hibernate replaces the field with its own PersistentSet and cannot
            // work through Set.of.
            user.setRoles(new HashSet<>(Set.of(role)));
            userRepository.save(user);
        }

        entityManager.flush();
        entityManager.clear();

        Statistics statistics = entityManager.getEntityManagerFactory()
                .unwrap(SessionFactory.class)
                .getStatistics();
        long before = statistics.getPrepareStatementCount();

        assertThat(userService.listActiveUsers()).isNotEmpty();

        return statistics.getPrepareStatementCount() - before;
    }

    private User newUser(String username, boolean active) {
        return userRepository.save(User.builder()
                .username(username)
                .email(username + "@example.com")
                .password("x")
                .fullName("User " + username)
                .active(active)
                .build());
    }
}
