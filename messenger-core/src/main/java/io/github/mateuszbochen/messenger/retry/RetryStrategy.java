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

/** Decides if and when a failed message is retried. */
public interface RetryStrategy {

    /** @param throwable the cause of the failed handling, or null */
    boolean isRetryable(Envelope envelope, Throwable throwable);

    /**
     * @param throwable the cause of the failed handling, or null
     *
     * @return the time to wait in milliseconds
     */
    long getWaitingTime(Envelope envelope, Throwable throwable);
}
