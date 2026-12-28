/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.transport;

import io.github.mateuszbochen.messenger.Envelope;

import java.util.List;

/** Internal: receiver that decorates another, but receives only 1 specific message. */
public final class SingleMessageReceiver implements Receiver {

    private final Receiver receiver;
    private Envelope envelope;

    public SingleMessageReceiver(Receiver receiver, Envelope envelope) {
        this.receiver = receiver;
        this.envelope = envelope;
    }

    @Override
    public Iterable<Envelope> get(int fetchSize) {
        if (envelope == null) {
            return List.of();
        }
        List<Envelope> envelopes = List.of(envelope);
        envelope = null;

        return envelopes;
    }

    @Override
    public void ack(Envelope envelope) {
        receiver.ack(envelope);
    }

    @Override
    public void reject(Envelope envelope) {
        receiver.reject(envelope);
    }
}
