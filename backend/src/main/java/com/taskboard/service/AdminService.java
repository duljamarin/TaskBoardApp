package com.taskboard.service;

import com.taskboard.exception.InvalidRequestException;
import com.taskboard.exception.ResourceNotFoundException;
import com.taskboard.model.dto.request.RoleAssignmentRequest;
import com.taskboard.model.dto.response.RoleDTO;
import com.taskboard.model.dto.response.UserDTO;
import com.taskboard.model.entity.Role;
import com.taskboard.model.entity.User;
import com.taskboard.repository.RoleRepository;
import com.taskboard.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class AdminService {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;

    @Transactional(readOnly = true)
    public List<UserDTO> getAllUsers() {
        log.info("Admin: Fetching all users");
        return userRepository.findAllWithRoles().stream()
                .map(UserDTO::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public UserDTO getUserById(Long userId) {
        log.info("Admin: Fetching user with id: {}", userId);
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", userId));
        return UserDTO.from(user);
    }

    /**
     * Grant a role.
     *
     * <p>Evicts {@code boardSummaries}: the board list a user sees depends on whether they are an
     * admin or moderator, so a cached list would otherwise keep showing the old scope until its
     * TTL expired. The per-board {@code boards} entries are untouched — a role change alters who
     * may see a board, never its contents.
     */
    @CacheEvict(value = "boardSummaries", allEntries = true)
    @Transactional
    public UserDTO assignRole(Long userId, RoleAssignmentRequest request) {
        log.info("Admin: Assigning role {} to user {}", request.roleName(), userId);

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", userId));

        Role.RoleName roleName = parseRoleName(request.roleName());
        Role role = roleRepository.findByName(roleName)
                .orElseThrow(() -> new ResourceNotFoundException("Role", "name", roleName));

        if (user.getRoles().contains(role)) {
            log.info("User {} already has role {}", userId, roleName);
            return UserDTO.from(user);
        }

        user.getRoles().add(role);
        userRepository.save(user);

        log.info("Role {} assigned to user {} successfully", roleName, userId);
        return UserDTO.from(user);
    }

    /**
     * Revoke a role. Evicts {@code boardSummaries} for the reason given on
     * {@link #assignRole(Long, RoleAssignmentRequest)}.
     */
    @CacheEvict(value = "boardSummaries", allEntries = true)
    @Transactional
    public UserDTO removeRole(Long userId, String roleName) {
        log.info("Admin: Removing role {} from user {}", roleName, userId);

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", userId));

        Role.RoleName roleEnum = parseRoleName(roleName);
        Role role = roleRepository.findByName(roleEnum)
                .orElseThrow(() -> new ResourceNotFoundException("Role", "name", roleEnum));

        if (user.getRoles().size() == 1 && user.getRoles().contains(role)) {
            throw new InvalidRequestException("Cannot remove the only role from a user");
        }

        user.getRoles().remove(role);
        userRepository.save(user);

        log.info("Role {} removed from user {} successfully", roleEnum, userId);
        return UserDTO.from(user);
    }

    /**
     * Enable or disable an account. Evicts {@code boardSummaries} so a disabled user's cached
     * board list cannot be served after their access is revoked.
     */
    @CacheEvict(value = "boardSummaries", allEntries = true)
    @Transactional
    public UserDTO toggleUserStatus(Long userId) {
        log.info("Admin: Toggling active status for user {}", userId);

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", userId));

        user.setActive(!user.isActive());
        userRepository.save(user);

        log.info("User {} active status set to {}", userId, user.isActive());
        return UserDTO.from(user);
    }

    @Transactional(readOnly = true)
    public List<RoleDTO> getAllRoles() {
        return roleRepository.findAll().stream()
                .map(RoleDTO::from)
                .toList();
    }

    private Role.RoleName parseRoleName(String name) {
        String normalized = name.toUpperCase().trim();
        if (!normalized.startsWith("ROLE_")) {
            normalized = "ROLE_" + normalized;
        }
        try {
            return Role.RoleName.valueOf(normalized);
        } catch (IllegalArgumentException e) {
            throw new InvalidRequestException("Invalid role name: " + name +
                    ". Valid roles are: ROLE_USER, ROLE_ADMIN, ROLE_MODERATOR");
        }
    }
}
