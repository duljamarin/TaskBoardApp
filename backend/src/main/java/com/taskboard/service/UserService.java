package com.taskboard.service;

import com.taskboard.model.dto.response.UserSummaryDTO;
import com.taskboard.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * User lookups for the rest of the application.
 *
 * <p>Exists so {@code UserController} does not reach straight into {@code UserRepository} — it was
 * the only controller with no service behind it.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;

    /**
     * Active users, for assignment pickers.
     */
    @Transactional(readOnly = true)
    public List<UserSummaryDTO> listActiveUsers() {
        log.debug("Fetching active user summaries");
        return userRepository.findActiveSummaries().stream()
                .map(UserSummaryDTO::from)
                .toList();
    }
}
