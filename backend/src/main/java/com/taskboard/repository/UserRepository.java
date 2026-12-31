package com.taskboard.repository;

import com.taskboard.model.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * Repository for User entity operations.
 */
@Repository
public interface UserRepository extends JpaRepository<User, Long> {

    /**
     * Find a user by username.
     */
    Optional<User> findByUsername(String username);

    /**
     * Check if a username exists.
     */
    boolean existsByUsername(String username);

    /**
     * Check if an email exists.
     */
    boolean existsByEmail(String email);

    /**
     * All users with their roles fetched, for the admin listing.
     *
     * <p>{@code roles} is EAGER, so {@code findAll()} issues a separate select per user; one join
     * fetch replaces them.
     */
    @Query("SELECT DISTINCT u FROM User u LEFT JOIN FETCH u.roles ORDER BY u.username ASC")
    List<User> findAllWithRoles();

    /**
     * Active users only, for assignment pickers. Filtering in the query rather than in memory
     * avoids loading every deactivated account and its roles.
     *
     * <p>The columns are selected individually rather than as {@code SELECT u}: selecting the
     * entity makes Spring Data load full {@code User} instances — and with them the EAGER
     * {@code roles} collection, one select per user — only to wrap each in a projection proxy.
     * Each alias has to match its {@link UserSummaryProjection} getter for the binding to resolve.
     */
    @Query("SELECT u.id AS id, u.username AS username, u.fullName AS fullName " +
           "FROM User u WHERE u.active = true ORDER BY u.username ASC")
    List<UserSummaryProjection> findActiveSummaries();

    /**
     * The few columns an assignment picker needs — no entity, no roles.
     */
    interface UserSummaryProjection {
        Long getId();

        String getUsername();

        String getFullName();
    }
}
