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
import io.github.mateuszbochen.messenger.transport.Sender;

import java.util.Map;

/**
 * Dispatched before a message is sent to its transports.
 *
 * <p>The event is <em>only</em> dispatched if the message will actually be sent to at least one transport, once whatever the number of
 * transports, and only the first time a message is sent, not when it is retried.
 */
public final class SendMessageToTransportsEvent {

    private Envelope envelope;
    private final Map<String, Sender> senders;

    public SendMessageToTransportsEvent(Envelope envelope, Map<String, Sender> senders) {
        this.envelope = envelope;
        this.senders = senders;
    }

    public Envelope getEnvelope() {
        return envelope;
    }

    public void setEnvelope(Envelope envelope) {
        this.envelope = envelope;
    }

    public Map<String, Sender> getSenders() {
        return senders;
    }
}
