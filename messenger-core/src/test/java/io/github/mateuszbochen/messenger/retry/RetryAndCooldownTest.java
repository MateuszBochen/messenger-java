/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.retry;

import static org.junit.jupiter.api.Assertions.*;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.cooldown.MultiplierCooldownStrategy;
import io.github.mateuszbochen.messenger.exception.HandlerFailedException;
import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import io.github.mateuszbochen.messenger.exception.RecoverableMessageHandlingException;
import io.github.mateuszbochen.messenger.exception.UnrecoverableMessageHandlingException;
import io.github.mateuszbochen.messenger.fixtures.DummyMessage;
import io.github.mateuszbochen.messenger.fixtures.MutableClock;
import io.github.mateuszbochen.messenger.stamp.RedeliveryStamp;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;

class RetryAndCooldownTest {

    @Test
    void multipliesTheDelay() {
        MultiplierRetryStrategy strategy = new MultiplierRetryStrategy(3, 1000, 2, 3000, 0);

        assertEquals(1000, strategy.getWaitingTime(retried(0), null));
        assertEquals(2000, strategy.getWaitingTime(retried(1), null));
        assertEquals(3000, strategy.getWaitingTime(retried(2), null));
        assertTrue(strategy.isRetryable(retried(2), null));
        assertFalse(strategy.isRetryable(retried(3), null));
        assertEquals(Long.MAX_VALUE, new MultiplierRetryStrategy(5000, 1000, 10, 0, 0).getWaitingTime(retried(4000), null));
        assertThrows(InvalidArgumentException.class, () -> new MultiplierRetryStrategy(3, 1000, 0.5, 0, 0));
    }

    @Test
    void keepsTheJitterInItsRange() {
        MultiplierRetryStrategy strategy = new MultiplierRetryStrategy(3, 1000, 1, 0, 0.1);
        for (int i = 0; i < 1000; i++) {
            long delay = strategy.getWaitingTime(retried(0), null);
            assertTrue(delay >= 900 && delay <= 1100, () -> "delay: " + delay);
        }
    }

    @Test
    void letsExceptionsDecide() {
        Envelope envelope = retried(10);
        RetryStrategy never = new MultiplierRetryStrategy(0, 1, 1, 0, 0);
        RetryStrategy always = new MultiplierRetryStrategy(100, 1, 1, 0, 0);
        Exception recoverable = new RecoverableMessageHandlingException("r", null, Duration.ofSeconds(3), true);
        Exception unrecoverable = new UnrecoverableMessageHandlingException("u");

        assertTrue(RetryDecider.shouldRetry(recoverable, envelope, never));
        assertFalse(RetryDecider.shouldRetry(unrecoverable, envelope, always));
        assertFalse(RetryDecider.shouldRetry(new HandlerFailedException(envelope, Map.of("a", unrecoverable)), envelope, always));
        assertTrue(RetryDecider.shouldRetry(new HandlerFailedException(envelope, Map.of("a", unrecoverable, "b", new RuntimeException())), envelope, always));
        assertEquals(3000, RetryDecider.getDelayFromException(new HandlerFailedException(envelope, Map.of("a", recoverable, "b", unrecoverable))));
        assertNull(RetryDecider.getDelayFromException(unrecoverable));
    }

    @Test
    void coolsDownAfterFailuresInARow() {
        MutableClock clock = new MutableClock();
        MultiplierCooldownStrategy strategy = new MultiplierCooldownStrategy(2, 1000, 2, 0, 0, clock);
        RuntimeException failure = new RuntimeException("down");

        strategy.recordFailure("t", null, failure);
        assertFalse(strategy.checkStatus("t").isCoolingDown());
        strategy.recordFailure("t", null, new UnrecoverableMessageHandlingException("not counted"));
        assertFalse(strategy.checkStatus("t").isCoolingDown());
        strategy.recordFailure("t", null, failure);
        assertEquals(clock.instant().plusMillis(1000), strategy.checkStatus("t").end());
        assertFalse(strategy.checkStatus("other").isCoolingDown());

        clock.advance(Duration.ofSeconds(1));
        assertFalse(strategy.checkStatus("t").isCoolingDown());
        strategy.recordFailure("t", null, failure);
        assertEquals(clock.instant().plusMillis(2000), strategy.checkStatus("t").end());
        clock.advance(Duration.ofSeconds(2));
        strategy.recordSuccess("t", null);
        strategy.recordFailure("t", null, failure);
        assertFalse(strategy.checkStatus("t").isCoolingDown());
    }

    private static Envelope retried(int count) {
        return new Envelope(new DummyMessage("x"), new RedeliveryStamp(count));
    }
}
