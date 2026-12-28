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

/**
 * Marker for exceptions to indicate that handling a message should have worked.
 *
 * <p>If something goes wrong while handling a message that's received from a transport and the message should be retried,
 * a handler can throw such an exception.
 */
public interface RecoverableException {

    /** Returns the time to wait before retrying, or null to let the retry strategy decide. */
    default Duration getRetryDelay() {
        return null;
    }

    /** Whether to retry even when the maximum number of retries has been reached. */
    default boolean forceRetry() {
        return true;
    }
}
