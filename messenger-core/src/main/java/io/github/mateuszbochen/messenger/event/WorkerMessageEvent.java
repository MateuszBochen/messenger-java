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
import io.github.mateuszbochen.messenger.stamp.Stamp;

/** Base class of the events about a message that a worker received. */
public abstract sealed class WorkerMessageEvent
    permits WorkerMessageFailedEvent, WorkerMessageHandledEvent, WorkerMessageReceivedEvent, WorkerMessageRetriedEvent, WorkerMessageSkipEvent {

    private Envelope envelope;
    private final String receiverName;

    WorkerMessageEvent(Envelope envelope, String receiverName) {
        this.envelope = envelope;
        this.receiverName = receiverName;
    }

    public Envelope getEnvelope() {
        return envelope;
    }

    /** Returns the name of the transport this message was received from. */
    public String getReceiverName() {
        return receiverName;
    }

    public void addStamps(Stamp... stamps) {
        envelope = envelope.with(stamps);
    }
}
