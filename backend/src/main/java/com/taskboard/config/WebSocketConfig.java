package com.taskboard.config;

import com.taskboard.security.CustomUserDetailsService;
import com.taskboard.security.JwtTokenProvider;
import com.taskboard.security.StompDestinationAuthorizer;
import com.taskboard.security.TokenType;
import com.taskboard.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.util.StringUtils;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

import java.security.Principal;
import java.util.List;

/**
 * WebSocket configuration for real-time communication.
 * Uses STOMP protocol over WebSocket with SockJS fallback.
 *
 * <p>Authentication and authorization both happen in the inbound channel interceptor:
 * <ul>
 *   <li>CONNECT without a valid access token for an enabled user is refused, so there are no
 *       anonymous sessions.</li>
 *   <li>SUBSCRIBE is checked against {@link StompDestinationAuthorizer}. Subscriptions are served
 *       by the simple broker and never reach a {@code @MessageMapping} method, so this is the only
 *       place they can be authorized.</li>
 * </ul>
 */
@Slf4j
@Configuration
@EnableWebSocketMessageBroker
@RequiredArgsConstructor
@Order(Ordered.HIGHEST_PRECEDENCE + 99)
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    @Value("${taskboard.websocket.allowed-origins}")
    private List<String> allowedOrigins;

    private final JwtTokenProvider jwtTokenProvider;
    private final CustomUserDetailsService userDetailsService;
    private final StompDestinationAuthorizer destinationAuthorizer;

    @Override
    public void configureMessageBroker(MessageBrokerRegistry config) {
        // Enable simple broker for topics that clients can subscribe to
        config.enableSimpleBroker("/topic", "/queue");

        // Set prefix for messages bound for @MessageMapping annotated methods
        config.setApplicationDestinationPrefixes("/app");

        // Set prefix for user-specific destinations
        config.setUserDestinationPrefix("/user");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(new AuthenticatingChannelInterceptor());
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        String[] origins = allowedOrigins.toArray(String[]::new);

        // SockJS endpoint for browsers, plus a plain WebSocket endpoint for native clients.
        registry.addEndpoint("/ws").setAllowedOrigins(origins).withSockJS();
        registry.addEndpoint("/ws").setAllowedOrigins(origins);
    }

    /**
     * Authenticates CONNECT frames and authorizes SUBSCRIBE frames.
     */
    private final class AuthenticatingChannelInterceptor implements ChannelInterceptor {

        @Override
        public Message<?> preSend(Message<?> message, MessageChannel channel) {
            StompHeaderAccessor accessor =
                    MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
            if (accessor == null || accessor.getCommand() == null) {
                return message;
            }

            switch (accessor.getCommand()) {
                case CONNECT -> authenticate(accessor);
                case SUBSCRIBE -> authorizeSubscription(accessor);
                case SEND -> requireAuthenticated(accessor);
                default -> { /* DISCONNECT, ACK and heartbeats carry nothing to check. */ }
            }

            return message;
        }

        private void authenticate(StompHeaderAccessor accessor) {
            String token = bearerToken(accessor);
            if (token == null) {
                throw refuse("Missing Authorization header on CONNECT");
            }

            UserPrincipal principal = jwtTokenProvider.parse(token, TokenType.ACCESS)
                    .flatMap(jwtTokenProvider::userIdOf)
                    .map(userDetailsService::loadUserById)
                    .orElseThrow(() -> refuse("Invalid or expired token on CONNECT"));

            if (!principal.isEnabled()) {
                throw refuse("Account is deactivated");
            }

            accessor.setUser(new UsernamePasswordAuthenticationToken(
                    principal, null, principal.getAuthorities()));
            log.debug("WebSocket connection authenticated for user: {}", principal.id());
        }

        /**
         * The bearer token from the CONNECT frame's native {@code Authorization} header.
         */
        private String bearerToken(StompHeaderAccessor accessor) {
            List<String> headers = accessor.getNativeHeader("Authorization");
            if (headers == null || headers.isEmpty()) {
                return null;
            }
            String header = headers.getFirst();
            if (!StringUtils.hasText(header) || !header.startsWith("Bearer ")) {
                return null;
            }
            return header.substring(7);
        }

        private void authorizeSubscription(StompHeaderAccessor accessor) {
            UserPrincipal user = currentUser(accessor);
            String destination = accessor.getDestination();

            if (!destinationAuthorizer.canSubscribe(destination, user)) {
                log.warn("User {} denied subscription to {}", user.id(), destination);
                throw refuse("Not permitted to subscribe to " + destination);
            }
        }

        private void requireAuthenticated(StompHeaderAccessor accessor) {
            currentUser(accessor);
        }

        private UserPrincipal currentUser(StompHeaderAccessor accessor) {
            Principal principal = accessor.getUser();
            if (principal instanceof UsernamePasswordAuthenticationToken token
                    && token.getPrincipal() instanceof UserPrincipal user) {
                return user;
            }
            throw refuse("Not authenticated");
        }

        /**
         * Aborts the frame. Spring turns this into a STOMP ERROR frame and closes the session.
         */
        private MessageDeliveryException refuse(String reason) {
            log.debug("Refusing STOMP frame: {}", reason);
            return new MessageDeliveryException(reason);
        }
    }
}
