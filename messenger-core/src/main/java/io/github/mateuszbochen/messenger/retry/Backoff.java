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

import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;

import java.util.concurrent.ThreadLocalRandom;

/** Internal: the exponential delays shared by the retry and the cooldown strategies. */
public final class Backoff {

    private Backoff() {
    }

    public static void validate(long delayMillis, double multiplier, long maxDelayMillis, double jitter) {
        if (delayMillis < 0) {
            throw new InvalidArgumentException("Delay must be greater than or equal to zero: \"%s\" given.".formatted(delayMillis));
        }
        if (!(multiplier >= 1)) {
            throw new InvalidArgumentException("Multiplier must be greater than or equal to one: \"%s\" given.".formatted(multiplier));
        }
        if (maxDelayMillis < 0) {
            throw new InvalidArgumentException("Max delay must be greater than or equal to zero: \"%s\" given.".formatted(maxDelayMillis));
        }
        if (!(jitter >= 0 && jitter <= 1)) {
            throw new InvalidArgumentException("Jitter must be between 0 and 1: \"%s\" given.".formatted(jitter));
        }
    }

    /**
     * @param minimumMillis the delay is at least this long, unless the maximum is shorter
     * @param maxDelayMillis 0 means no maximum
     */
    public static long delay(long delayMillis, double multiplier, int exponent, double jitter, long minimumMillis, long maxDelayMillis) {
        double delay = delayMillis * Math.pow(multiplier, exponent);
        if (jitter > 0) {
            delay += delay * jitter * (2 * ThreadLocalRandom.current().nextDouble() - 1);
        }
        delay = Math.max(delay, minimumMillis);
        if (maxDelayMillis != 0 && delay > maxDelayMillis) {
            return maxDelayMillis;
        }

        // the cast saturates at Long.MAX_VALUE
        return (long) Math.ceil(delay);
    }
}
