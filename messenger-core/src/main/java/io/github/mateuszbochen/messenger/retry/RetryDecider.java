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
import io.github.mateuszbochen.messenger.exception.HandlerFailedException;
import io.github.mateuszbochen.messenger.exception.RecoverableException;
import io.github.mateuszbochen.messenger.exception.UnrecoverableException;

import java.time.Duration;
import java.util.Comparator;
import java.util.stream.Stream;

/** Internal: decides whether a failed message should be retried, from the exception and the retry strategy. */
public final class RetryDecider {

    private RetryDecider() {
    }

    public static boolean shouldRetry(Throwable e, Envelope envelope, RetryStrategy retryStrategy) {
        Boolean decision = decideFromException(e);

        return decision == null ? retryStrategy.isRetryable(envelope, e) : decision;
    }

    /** Returns true when the exception forces a retry, false when it forbids one, and null when the retry strategy decides. */
    public static Boolean decideFromException(Throwable e) {
        if (e instanceof RecoverableException recoverable && recoverable.forceRetry()) {
            return true;
        }
        // one nested recoverable exception is enough to retry, but all of them must be unrecoverable to give up
        if (e instanceof HandlerFailedException failure) {
            boolean shouldNotRetry = true;
            for (Throwable nested : failure.getWrappedExceptions().values()) {
                if (nested instanceof RecoverableException recoverable && recoverable.forceRetry()) {
                    return true;
                }
                if (!(nested instanceof UnrecoverableException)) {
                    shouldNotRetry = false;
                }
            }
            if (shouldNotRetry) {
                return false;
            }
        }

        return e instanceof UnrecoverableException ? false : null;
    }

    /**
     * Returns the delay in milliseconds that the exception asks to wait before a retry, or null when it asks for none.
     *
     * <p>When several handlers failed, the shortest delay wins.
     */
    public static Long getDelayFromException(Throwable e) {
        Stream<Throwable> exceptions = e instanceof HandlerFailedException failure
            ? Stream.concat(Stream.of(e), failure.getWrappedExceptions().values().stream())
            : Stream.of(e);

        return exceptions
            .map(exception -> exception instanceof RecoverableException recoverable ? recoverable.getRetryDelay() : null)
            .filter(delay -> delay != null && !delay.isNegative())
            .map(Duration::toMillis)
            .min(Comparator.naturalOrder())
            .orElse(null);
    }
}
