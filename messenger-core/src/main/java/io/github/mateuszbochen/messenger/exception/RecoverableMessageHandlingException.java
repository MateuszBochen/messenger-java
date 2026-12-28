/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.exception;

import java.time.Duration;

/** A concrete implementation of {@link RecoverableException} that can be used directly. */
public class RecoverableMessageHandlingException extends MessengerException implements RecoverableException {

    private final Duration retryDelay;
    private final boolean forceRetry;

    public RecoverableMessageHandlingException(String message) {
        this(message, null, null, true);
    }

    /**
     * @param retryDelay the time to wait before the retry, or null
     * @param forceRetry when true, the message is retried regardless of the configured maximum, which can cause unbounded retries;
     *                   pass false to let the retry strategy bound the number of attempts
     */
    public RecoverableMessageHandlingException(String message, Throwable cause, Duration retryDelay, boolean forceRetry) {
        super(message, cause);
        this.retryDelay = retryDelay;
        this.forceRetry = forceRetry;
    }

    @Override
    public Duration getRetryDelay() {
        return retryDelay;
    }

    @Override
    public boolean forceRetry() {
        return forceRetry;
    }
}
