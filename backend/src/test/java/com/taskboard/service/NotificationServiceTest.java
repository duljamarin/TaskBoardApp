package com.taskboard.service;

import com.taskboard.exception.ResourceNotFoundException;
import com.taskboard.model.dto.response.NotificationDTO;
import com.taskboard.model.entity.Notification;
import com.taskboard.model.entity.NotificationType;
import com.taskboard.model.entity.User;
import com.taskboard.repository.NotificationRepository;
import com.taskboard.repository.UserRepository;
import com.taskboard.service.event.NotificationCreatedAppEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class NotificationServiceTest {

    @Mock
    private NotificationRepository notificationRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @InjectMocks
    private NotificationService notificationService;

    @Captor
    private ArgumentCaptor<NotificationCreatedAppEvent> eventCaptor;

    private User testUser;
    private Notification testNotification;

    @BeforeEach
    void setUp() {
        testUser = User.builder()
                .id(1L)
                .username("testuser")
                .email("test@example.com")
                .fullName("Test User")
                .active(true)
                .build();

        testNotification = Notification.builder()
                .id(500L)
                .user(testUser)
                .type(NotificationType.CARD_ASSIGNED)
                .title("Card assigned")
                .message("You were assigned to 'Test Card'")
                .referenceId(1000L)
                .referenceType("CARD")
                .read(false)
                .createdAt(LocalDateTime.now())
                .build();
    }

    // --- createNotification ---

    @Test
    void createNotification_WithValidUser_ShouldPersistAndReturnDTO() {
        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));
        when(notificationRepository.save(any(Notification.class)))
                .thenAnswer(invocation -> {
                    Notification saved = invocation.getArgument(0);
                    saved.setId(501L);
                    return saved;
                });

        NotificationDTO result = notificationService.createNotification(
                1L, NotificationType.COMMENT_ADDED, "New comment", "Someone replied", 1000L, "CARD");

        assertThat(result.id()).isEqualTo(501L);
        // The enum is flattened to its name on the way out.
        assertThat(result.type()).isEqualTo("COMMENT_ADDED");
        assertThat(result.title()).isEqualTo("New comment");
        assertThat(result.message()).isEqualTo("Someone replied");
        assertThat(result.referenceId()).isEqualTo(1000L);
        assertThat(result.referenceType()).isEqualTo("CARD");
        assertThat(result.read()).isFalse();
    }

    @Test
    void createNotification_ShouldAttachTheNotificationToItsRecipient() {
        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));
        when(notificationRepository.save(any(Notification.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        notificationService.createNotification(
                1L, NotificationType.CARD_MOVED, "Card moved", "A card moved", 1000L, "CARD");

        verify(notificationRepository).save(argThat(notification ->
                notification.getUser() == testUser && !notification.isRead()));
    }

    @Test
    void createNotification_ShouldPublishNotificationCreatedEventForTheRecipient() {
        when(userRepository.findById(1L)).thenReturn(Optional.of(testUser));
        when(notificationRepository.save(any(Notification.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        NotificationDTO result = notificationService.createNotification(
                1L, NotificationType.BOARD_SHARED, "Board shared", "A board was shared", 10L, "BOARD");

        verify(eventPublisher).publishEvent(eventCaptor.capture());
        NotificationCreatedAppEvent event = eventCaptor.getValue();
        assertThat(event.userId()).isEqualTo(1L);
        // The same DTO instance is returned to the caller and carried on the event.
        assertThat(event.notification()).isSameAs(result);
    }

    @Test
    void createNotification_WithUnknownUser_ShouldThrowResourceNotFoundException() {
        when(userRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> notificationService.createNotification(
                99L, NotificationType.CARD_ASSIGNED, "Card assigned", "msg", 1000L, "CARD"))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("User");

        verify(notificationRepository, never()).save(any());
        verify(eventPublisher, never()).publishEvent(any(NotificationCreatedAppEvent.class));
    }

    // --- getNotifications ---

    @Test
    void getNotifications_ShouldReturnTheRequestedPageMappedToDTOs() {
        Pageable pageable = PageRequest.of(0, 20);
        when(notificationRepository.findByUserIdOrderByCreatedAtDesc(1L, pageable))
                .thenReturn(new PageImpl<>(List.of(testNotification), pageable, 1));

        Page<NotificationDTO> result = notificationService.getNotifications(1L, pageable);

        assertThat(result.getTotalElements()).isEqualTo(1);
        assertThat(result.getContent()).singleElement().satisfies(dto -> {
            assertThat(dto.id()).isEqualTo(500L);
            assertThat(dto.type()).isEqualTo("CARD_ASSIGNED");
        });
    }

    @Test
    void getNotifications_ShouldScopeTheQueryToTheRequestingUser() {
        Pageable pageable = PageRequest.of(0, 20);
        when(notificationRepository.findByUserIdOrderByCreatedAtDesc(2L, pageable))
                .thenReturn(Page.empty(pageable));

        assertThat(notificationService.getNotifications(2L, pageable)).isEmpty();

        verify(notificationRepository).findByUserIdOrderByCreatedAtDesc(2L, pageable);
        verify(notificationRepository, never()).findAll(any(Pageable.class));
    }

    // --- getUnreadNotifications ---

    @Test
    void getUnreadNotifications_ShouldReturnOnlyUnreadOnes() {
        when(notificationRepository.findByUserIdAndReadFalseOrderByCreatedAtDesc(1L))
                .thenReturn(List.of(testNotification));

        List<NotificationDTO> result = notificationService.getUnreadNotifications(1L);

        assertThat(result).singleElement().satisfies(dto -> {
            assertThat(dto.id()).isEqualTo(500L);
            assertThat(dto.read()).isFalse();
        });
    }

    @Test
    void getUnreadNotifications_WhenNoneUnread_ShouldReturnEmptyList() {
        when(notificationRepository.findByUserIdAndReadFalseOrderByCreatedAtDesc(1L))
                .thenReturn(List.of());

        assertThat(notificationService.getUnreadNotifications(1L)).isEmpty();
    }

    // --- getUnreadCount ---

    @Test
    void getUnreadCount_ShouldDelegateToTheScopedCountQuery() {
        when(notificationRepository.countByUserIdAndReadFalse(1L)).thenReturn(3L);

        assertThat(notificationService.getUnreadCount(1L)).isEqualTo(3L);
    }

    // --- markAsRead ---

    @Test
    void markAsRead_WithOwnNotification_ShouldFlipTheReadFlag() {
        when(notificationRepository.findByIdAndUserId(500L, 1L)).thenReturn(Optional.of(testNotification));
        when(notificationRepository.save(testNotification)).thenReturn(testNotification);

        NotificationDTO result = notificationService.markAsRead(500L, 1L);

        assertThat(result.read()).isTrue();
        assertThat(testNotification.isRead()).isTrue();
    }

    @Test
    void markAsRead_WhenAlreadyRead_ShouldStayRead() {
        testNotification.setRead(true);
        when(notificationRepository.findByIdAndUserId(500L, 1L)).thenReturn(Optional.of(testNotification));
        when(notificationRepository.save(testNotification)).thenReturn(testNotification);

        assertThat(notificationService.markAsRead(500L, 1L).read()).isTrue();
    }

    /**
     * Scoping happens in the query, not by loading the row and comparing owners — so another user's
     * notification is indistinguishable from a missing one and the service never confirms it exists.
     */
    @Test
    void markAsRead_WithAnotherUsersNotification_ShouldThrowResourceNotFoundException() {
        when(notificationRepository.findByIdAndUserId(500L, 2L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> notificationService.markAsRead(500L, 2L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Notification");

        verify(notificationRepository, never()).findById(anyLong());
        verify(notificationRepository, never()).save(any());
        assertThat(testNotification.isRead()).isFalse();
    }

    @Test
    void markAsRead_WithUnknownNotification_ShouldThrowResourceNotFoundException() {
        when(notificationRepository.findByIdAndUserId(999L, 1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> notificationService.markAsRead(999L, 1L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Notification");
    }

    // --- markAllAsRead ---

    @Test
    void markAllAsRead_ShouldReturnTheNumberOfRowsUpdated() {
        when(notificationRepository.markAllAsReadByUserId(1L)).thenReturn(4);

        assertThat(notificationService.markAllAsRead(1L)).isEqualTo(4);
    }

    @Test
    void markAllAsRead_WhenNothingUnread_ShouldReturnZero() {
        when(notificationRepository.markAllAsReadByUserId(1L)).thenReturn(0);

        assertThat(notificationService.markAllAsRead(1L)).isZero();
        verify(notificationRepository).markAllAsReadByUserId(1L);
    }
}
