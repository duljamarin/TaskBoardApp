package com.taskboard.controller;

import com.taskboard.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.stereotype.Controller;

import java.security.Principal;

/**
 * WebSocket controller for inbound STOMP messages.
 *
 * <p>Board state is never mutated or broadcast from here. Clients change state over REST, and the
 * server broadcasts the committed result from {@code BoardEventListener}; a handler that echoed
 * client-supplied moves back to the board topic would let any member fabricate updates for
 * everyone else.
 *
 * <p>Subscription authorization happens in the inbound channel interceptor — see
 * {@code WebSocketConfig} — because SUBSCRIBE frames never reach these methods.
 */
@Slf4j
@Controller
@RequiredArgsConstructor
public class WebSocketController {

    /**
     * Acknowledges a client's board subscription. Nothing is broadcast: the client already has its
     * own subscription to the board topic by the time this arrives.
     */
    @MessageMapping("/board/{boardId}/subscribe")
    public void handleBoardSubscription(
            @DestinationVariable Long boardId,
            Principal principal) {

        UserPrincipal user = extractUserPrincipal(principal);
        log.debug("WebSocket: user {} acknowledged subscription to board {}", user.id(), boardId);
    }

    /**
     * Extracts the UserPrincipal from the STOMP session principal.
     * Spring STOMP stores the UsernamePasswordAuthenticationToken (set during CONNECT)
     * as the session Principal, so we unwrap it here to get the actual UserPrincipal.
     */
    private UserPrincipal extractUserPrincipal(Principal principal) {
        if (principal instanceof UsernamePasswordAuthenticationToken token
                && token.getPrincipal() instanceof UserPrincipal userPrincipal) {
            return userPrincipal;
        }
        throw new AccessDeniedException("User not authenticated");
    }
}
