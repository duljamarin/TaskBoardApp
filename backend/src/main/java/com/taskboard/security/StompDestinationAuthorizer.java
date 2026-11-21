package com.taskboard.security;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Decides whether a STOMP session may subscribe to a destination.
 *
 * <p>SUBSCRIBE frames are handled by the simple broker and never reach a {@code @MessageMapping}
 * method, so method-level security does not see them. Without this check any connected session
 * could read every board's mutations and every user's notifications.
 *
 * <p>Unknown destinations are denied, so a new topic is unreadable until a rule is added for it
 * rather than world-readable by default.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StompDestinationAuthorizer {

    private static final String BOARD_PREFIX = "/topic/board/";
    private static final String CARD_PREFIX = "/topic/card/";
    private static final String NOTIFICATIONS_PREFIX = "/topic/notifications/";

    private final AuthorizationService authorizationService;

    /**
     * Whether {@code user} may subscribe to {@code destination}.
     */
    public boolean canSubscribe(String destination, UserPrincipal user) {
        if (destination == null) {
            return false;
        }

        // Spring rewrites /user/** to a session-private destination, so it is already scoped.
        if (destination.startsWith("/user/")) {
            return true;
        }
        if (destination.startsWith(BOARD_PREFIX)) {
            return idIn(destination, BOARD_PREFIX)
                    .filter(boardId -> authorizationService.canAccessBoard(boardId, user))
                    .isPresent();
        }
        if (destination.startsWith(CARD_PREFIX)) {
            return idIn(destination, CARD_PREFIX)
                    .filter(cardId -> authorizationService.canAccessCard(cardId, user))
                    .isPresent();
        }
        if (destination.startsWith(NOTIFICATIONS_PREFIX)) {
            return idIn(destination, NOTIFICATIONS_PREFIX)
                    .filter(userId -> userId.equals(user.id()))
                    .isPresent();
        }

        log.debug("Denied subscription to unmapped destination {}", destination);
        return false;
    }

    /**
     * The trailing id of a destination, or empty when the remainder is not a single numeric
     * segment — so {@code /topic/board/1/secret} and {@code /topic/board/*} are both rejected.
     */
    private static Optional<Long> idIn(String destination, String prefix) {
        String remainder = destination.substring(prefix.length());
        try {
            return Optional.of(Long.parseLong(remainder));
        } catch (NumberFormatException ex) {
            log.debug("Denied subscription to malformed destination {}", destination);
            return Optional.empty();
        }
    }
}
