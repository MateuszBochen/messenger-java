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

/** Dispatched when a message was received from a transport and handling failed. */
public final class WorkerMessageFailedEvent extends WorkerMessageEvent {

    private final Throwable throwable;
    private boolean willRetry;

    public WorkerMessageFailedEvent(Envelope envelope, String receiverName, Throwable throwable) {
        super(envelope, receiverName);
        this.throwable = throwable;
    }

    public Throwable getThrowable() {
        return throwable;
    }

    public boolean willRetry() {
        return willRetry;
    }

    public void setForRetry() {
        willRetry = true;
    }
}
