/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.execution;

import io.github.mateuszbochen.messenger.Envelope;

import java.time.Duration;

/** Decides in which thread the messages of a worker are handled. The worker calls it from its own thread only. */
public interface ExecutionStrategy {

    void execute(Envelope envelope, ExecutionCallback callback);

    /** Tells whether the worker must stop fetching messages until {@link #await} returns true. */
    boolean shouldPauseConsumption();

    /**
     * Waits until a message is handled, and calls its callback.
     *
     * @param timeout the time to wait at most, or null to wait until a message is handled
     *
     * @return false when no message was handled in time, or when none is being handled
     */
    boolean await(Duration timeout) throws InterruptedException;

    /**
     * Calls the callbacks of the messages that were handled.
     *
     * @param force whether to wait for all the messages being handled
     *
     * @return whether some messages were handled
     */
    boolean flush(boolean force) throws InterruptedException;

    void shutdown();
}
