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

/**
 * Decides when a worker stops consuming a transport for a while, after messages received from it failed or fetching from it failed.
 *
 * <p>The failed messages are retried or sent to the failure transport as usual. The cooldown keeps the worker from handling the next
 * messages while the cause of the failures would make them fail too.
 */
public interface CooldownStrategy {

    /**
     * Checks whether the transport is cooling down.
     *
     * <p>The worker calls it once, right before each fetch from the transport, and skips the transport while it is cooling down.
     * This is where the strategy decides, so it may change its state, to grant a trial call for example. As a fetch can find no message,
     * no {@code recordSuccess()} or {@code recordFailure()} call is guaranteed to follow.
     */
    CooldownStatus checkStatus(String transportName);

    void recordSuccess(String transportName, Envelope envelope);

    /** @param envelope the failed message, with the stamps added by the listeners of its failure, or null when fetching messages failed */
    void recordFailure(String transportName, Envelope envelope, Throwable throwable);
}
