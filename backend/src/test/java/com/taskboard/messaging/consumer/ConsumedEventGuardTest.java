package com.taskboard.messaging.consumer;

import com.taskboard.repository.ConsumedEventRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * The consumer idempotency gate.
 *
 * <p>The failure that matters here is a silent {@code true} — the guard reporting "not yet consumed"
 * for an event another delivery already handled, which turns at-least-once delivery into a duplicate
 * notification row or a double-counted metric. Every test below is written around that: a
 * {@code false} must only ever be produced by the repository actually refusing the insert, and
 * nothing that goes wrong may be converted into a permissive {@code true}.
 *
 * <p>The same guard is exercised against the real {@code consumed_events} unique constraint in
 * {@code OutboxDeliveryIntegrationTest}; this covers the branching above that query.
 */
@ExtendWith(MockitoExtension.class)
class ConsumedEventGuardTest {

    private static final String CONSUMER = "analytics";
    private static final String EVENT_ID = "outbox-42";

    @Mock
    private ConsumedEventRepository consumedEventRepository;

    @InjectMocks
    private ConsumedEventGuard consumedEventGuard;

    @Test
    void claim_FirstDelivery_ShouldBeGranted() {
        when(consumedEventRepository.tryClaim(CONSUMER, EVENT_ID)).thenReturn(1);

        assertThat(consumedEventGuard.claim(CONSUMER, EVENT_ID)).isTrue();

        verify(consumedEventRepository).tryClaim(CONSUMER, EVENT_ID);
    }

    /**
     * {@code tryClaim} is an {@code INSERT ... ON CONFLICT DO NOTHING}, so a redelivery is reported
     * as zero affected rows rather than as an exception.
     */
    @Test
    void claim_RedeliveryOfSameEventId_ShouldBeRefused() {
        when(consumedEventRepository.tryClaim(CONSUMER, EVENT_ID)).thenReturn(0);

        assertThat(consumedEventGuard.claim(CONSUMER, EVENT_ID))
                .as("a second delivery of the same event must not be handled again")
                .isFalse();
    }

    /**
     * Each consumer has to handle every event once, so the claim is keyed by consumer as well as by
     * event id and one consumer winning must not lock another out.
     */
    @Test
    void claim_SameEventForDifferentConsumers_ShouldBeIndependent() {
        when(consumedEventRepository.tryClaim("analytics", EVENT_ID)).thenReturn(0);
        when(consumedEventRepository.tryClaim("notifications", EVENT_ID)).thenReturn(1);

        assertThat(consumedEventGuard.claim("analytics", EVENT_ID)).isFalse();
        assertThat(consumedEventGuard.claim("notifications", EVENT_ID)).isTrue();
    }

    /**
     * A message with no id cannot be deduplicated. Handling it twice is the documented, deliberate
     * trade against dropping it — but it must not cost a pointless INSERT either.
     */
    @Test
    void claim_WithNullEventId_ShouldBeGrantedWithoutTouchingTheRepository() {
        assertThat(consumedEventGuard.claim(CONSUMER, null)).isTrue();

        verifyNoInteractions(consumedEventRepository);
    }

    @Test
    void claim_WithBlankEventId_ShouldBeGrantedWithoutTouchingTheRepository() {
        assertThat(consumedEventGuard.claim(CONSUMER, "   ")).isTrue();

        verifyNoInteractions(consumedEventRepository);
    }

    /**
     * The persistence race is settled by the unique constraint inside the single
     * {@code ON CONFLICT DO NOTHING} statement, which is why no integrity violation is expected on
     * this path at all. Should one reach the guard anyway — a foreign key, a different constraint,
     * a dialect without {@code ON CONFLICT} support — it must surface, because swallowing it would
     * hand the caller a permissive {@code true} for an event that may already have been handled.
     */
    @Test
    void claim_WhenInsertRaisesIntegrityViolation_ShouldPropagateRatherThanGrant() {
        when(consumedEventRepository.tryClaim(CONSUMER, EVENT_ID))
                .thenThrow(new DataIntegrityViolationException("duplicate key value"));

        assertThatThrownBy(() -> consumedEventGuard.claim(CONSUMER, EVENT_ID))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    /**
     * Only a zero row count means "already claimed". Anything else the driver reports is a win, and
     * must not be read as a duplicate: refusing a first delivery silently drops the event.
     */
    @Test
    void claim_WhenInsertReportsMoreThanOneRow_ShouldStillBeGranted() {
        when(consumedEventRepository.tryClaim(CONSUMER, EVENT_ID)).thenReturn(2);

        assertThat(consumedEventGuard.claim(CONSUMER, EVENT_ID)).isTrue();
    }

    @Test
    void claim_ShouldQueryExactlyOncePerDelivery() {
        when(consumedEventRepository.tryClaim(CONSUMER, EVENT_ID)).thenReturn(1);

        consumedEventGuard.claim(CONSUMER, EVENT_ID);

        verify(consumedEventRepository).tryClaim(CONSUMER, EVENT_ID);
        verifyNoMoreInteractions(consumedEventRepository);
    }

    /**
     * The claim has to commit independently of whatever the consumer does next, otherwise a loser
     * would only be recognised at the caller's commit and the whole gate would be decorative. That
     * is a property of the annotation, not of the body, so it is asserted directly.
     */
    @Test
    void claim_ShouldRunInItsOwnTransaction() throws NoSuchMethodException {
        Method claim = ConsumedEventGuard.class.getMethod("claim", String.class, String.class);

        Transactional transactional = claim.getAnnotation(Transactional.class);

        assertThat(transactional)
                .as("claim() must carry its own transaction boundary")
                .isNotNull();
        assertThat(transactional.propagation()).isEqualTo(Propagation.REQUIRES_NEW);
    }
}
