/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.cooldown;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import io.github.mateuszbochen.messenger.exception.RejectRedeliveredMessageException;
import io.github.mateuszbochen.messenger.retry.Backoff;
import io.github.mateuszbochen.messenger.retry.RetryDecider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.time.InstantSource;
import java.util.HashMap;
import java.util.Map;

/**
 * Cools a transport down once messages received from it, or fetching from it, failed a number of times in a row.
 *
 * <p>For example, with a threshold of 3, a delay of 1000 ms and a multiplier of 2, the third failure in a row starts a cooldown of
 * 1 second, the fourth one 2 seconds, and the fifth one 4 seconds.
 *
 * <p>A cooldown lasts at least the retry delay that the failure asks for through {@code RecoverableException}, up to the maximum duration.
 * A message handled successfully resets the count. Some failures are not counted: the ones that forbid a retry, because the message itself
 * caused them, the redeliveries that were rejected, because no handler ran, and the ones during a cooldown, because their messages were in
 * flight when it started.
 *
 * <p>The count and the cooldowns are kept in memory, so each process counts its own failures and cools down on its own.
 */
public final class MultiplierCooldownStrategy implements CooldownStrategy {

    private static final Logger LOGGER = LoggerFactory.getLogger(MultiplierCooldownStrategy.class);

    private final int failureThreshold;
    private final long delayMillis;
    private final double multiplier;
    private final long maxDelayMillis;
    private final double jitter;
    private final InstantSource clock;
    private final Map<String, Integer> failureCounts = new HashMap<>();
    private final Map<String, Instant> cooldownEnds = new HashMap<>();

    public MultiplierCooldownStrategy() {
        this(5, 1000, 2, 60000, 0.1, InstantSource.system());
    }

    /**
     * @param failureThreshold the number of failures in a row that start a cooldown
     * @param delayMillis      the duration of the first cooldown
     * @param multiplier       the multiplier to apply to the duration for each further failure in a row
     * @param maxDelayMillis   the maximum duration to allow, 0 means no maximum
     * @param jitter           the randomness to apply to the duration, between 0 and 1
     */
    public MultiplierCooldownStrategy(int failureThreshold, long delayMillis, double multiplier, long maxDelayMillis, double jitter, InstantSource clock) {
        if (failureThreshold < 1) {
            throw new InvalidArgumentException("Failure threshold must be greater than zero: \"%s\" given.".formatted(failureThreshold));
        }
        Backoff.validate(delayMillis, multiplier, maxDelayMillis, jitter);
        this.failureThreshold = failureThreshold;
        this.delayMillis = delayMillis;
        this.multiplier = multiplier;
        this.maxDelayMillis = maxDelayMillis;
        this.jitter = jitter;
        this.clock = clock;
    }

    @Override
    public synchronized CooldownStatus checkStatus(String transportName) {
        if (!isCoolingDown(transportName)) {
            cooldownEnds.remove(transportName);

            return CooldownStatus.inactive();
        }

        return CooldownStatus.until(cooldownEnds.get(transportName));
    }

    @Override
    public synchronized void recordSuccess(String transportName, Envelope envelope) {
        failureCounts.remove(transportName);
    }

    @Override
    public synchronized void recordFailure(String transportName, Envelope envelope, Throwable throwable) {
        if (throwable instanceof RejectRedeliveredMessageException || Boolean.FALSE.equals(RetryDecider.decideFromException(throwable)) || isCoolingDown(transportName)) {
            return;
        }
        int failureCount = failureCounts.merge(transportName, 1, Integer::sum);
        if (failureCount < failureThreshold) {
            return;
        }
        // the retry delay asked by the failure, like the "Retry-After" header of an API, is a minimum
        Long minimum = RetryDecider.getDelayFromException(throwable);
        long delay = Backoff.delay(delayMillis, multiplier, failureCount - failureThreshold, jitter, minimum == null ? 0 : minimum, maxDelayMillis);
        if (delay <= 0) {
            return;
        }
        cooldownEnds.put(transportName, clock.instant().plusMillis(delay));
        LOGGER.warn("Transport {} cools down for {} ms after {} failure(s) in a row.", transportName, delay, failureCount);
    }

    private boolean isCoolingDown(String transportName) {
        Instant end = cooldownEnds.get(transportName);

        return end != null && end.isAfter(clock.instant());
    }
}
