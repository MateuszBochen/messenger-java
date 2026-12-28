/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.ratelimiter;

import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** Allows bursts of {@code limit} messages, and {@code limit} messages per interval on average. */
public final class TokenBucketRateLimiter implements RateLimiter {

    private final double limit;
    private final double tokensPerNano;
    private final LongSupplier nanoClock;
    private double tokens;
    private long refilledAt;

    public TokenBucketRateLimiter(int limit, Duration interval) {
        this(limit, interval, System::nanoTime);
    }

    TokenBucketRateLimiter(int limit, Duration interval, LongSupplier nanoClock) {
        if (limit <= 0 || interval.isZero() || interval.isNegative()) {
            throw new InvalidArgumentException("The limit and the interval of a rate limiter must be greater than zero.");
        }
        this.limit = limit;
        this.tokensPerNano = limit / (double) interval.toNanos();
        this.nanoClock = nanoClock;
        this.tokens = limit;
        this.refilledAt = nanoClock.getAsLong();
    }

    @Override
    public boolean tryAcquire() {
        return reserve() == 0;
    }

    @Override
    public void acquire() throws InterruptedException {
        for (long wait = reserve(); wait > 0; wait = reserve()) {
            TimeUnit.NANOSECONDS.sleep(wait);
        }
    }

    /** Takes a token and returns 0, or returns the nanoseconds until one is available. */
    private synchronized long reserve() {
        long now = nanoClock.getAsLong();
        tokens = Math.min(limit, tokens + (now - refilledAt) * tokensPerNano);
        refilledAt = now;
        // the refill is a sum of doubles, which can end up a hair below a whole token
        if (tokens >= 1 - 1e-9) {
            tokens = Math.max(0, tokens - 1);

            return 0;
        }

        return Math.max(1, (long) Math.ceil((1 - tokens) / tokensPerNano));
    }
}
