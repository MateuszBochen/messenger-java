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

import java.util.function.BooleanSupplier;

/** Gets the outcome of the execution of a message. */
public interface ExecutionCallback {

    /**
     * Called in the thread of the worker once the message was dispatched.
     *
     * @param acknowledged tells whether the message already has its outcome, which can happen later when a batch handler holds the message
     * @param error        what the bus threw, or null
     */
    void onHandled(Envelope envelope, BooleanSupplier acknowledged, Throwable error);

    /** Called, from any thread, when a batch handler tells the outcome of the message. */
    void onAcknowledged(Ack ack);
}
