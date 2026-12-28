/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.event;

import io.github.mateuszbochen.messenger.Envelope;

/** Dispatched when a message was received from a transport but before it is sent to the bus. */
public final class WorkerMessageReceivedEvent extends WorkerMessageEvent {

    private boolean shouldHandle = true;

    public WorkerMessageReceivedEvent(Envelope envelope, String receiverName) {
        super(envelope, receiverName);
    }

    public boolean shouldHandle() {
        return shouldHandle;
    }

    /** Tells whether the worker handles the message; when it does not, the listener is in charge of acknowledging it. */
    public void setShouldHandle(boolean shouldHandle) {
        this.shouldHandle = shouldHandle;
    }
}
