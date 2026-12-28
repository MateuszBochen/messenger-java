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

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.stamp.RedeliveryStamp;

/**
 * A retry strategy with a constant or exponential retry delay.
 *
 * <p>For example, with a delay of 10000 ms and a multiplier of 1, each retry waits 10 seconds. With a multiplier of 2, the first retry
 * waits 10 seconds, the second one 20 seconds and the third one 40 seconds.
 */
public class MultiplierRetryStrategy implements RetryStrategy {

    private final int maxRetries;
    private final long delayMillis;
    private final double multiplier;
    private final long maxDelayMillis;
    private final double jitter;

    /** Retries 3 times, after 1, 2 and 4 seconds. */
    public MultiplierRetryStrategy() {
        this(3, 1000, 2, 0, 0.1);
    }

    /**
     * @param maxRetries     the maximum number of times to retry
     * @param delayMillis    the time to delay, or the initial value when a multiplier is used
     * @param multiplier     the multiplier to apply to the delay each time a retry occurs
     * @param maxDelayMillis the maximum delay to allow, 0 means no maximum
     * @param jitter         the randomness to apply to the delay, between 0 and 1
     */
    public MultiplierRetryStrategy(int maxRetries, long delayMillis, double multiplier, long maxDelayMillis, double jitter) {
        Backoff.validate(delayMillis, multiplier, maxDelayMillis, jitter);
        this.maxRetries = maxRetries;
        this.delayMillis = delayMillis;
        this.multiplier = multiplier;
        this.maxDelayMillis = maxDelayMillis;
        this.jitter = jitter;
    }

    @Override
    public boolean isRetryable(Envelope envelope, Throwable throwable) {
        return RedeliveryStamp.getRetryCountFromEnvelope(envelope) < maxRetries;
    }

    @Override
    public long getWaitingTime(Envelope envelope, Throwable throwable) {
        return Backoff.delay(delayMillis, multiplier, RedeliveryStamp.getRetryCountFromEnvelope(envelope), jitter, 0, maxDelayMillis);
    }
}
