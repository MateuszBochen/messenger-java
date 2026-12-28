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
import io.github.mateuszbochen.messenger.exception.TransportException;

/** Reads messages from a transport. */
public interface Receiver {

    /**
     * Receives some messages.
     *
     * <p>While this method could return an unlimited number of messages, the intention is that it returns only one, or a "small number" of
     * messages each time, so that the worker can check its other receivers in between. The result can be lazy: the worker asks for the next
     * message only when it is ready to handle it.
     *
     * <p>If applicable, the envelopes should contain a {@code TransportMessageIdStamp}. If a received message cannot be decoded, the transport
     * should return an envelope containing a {@code MessageDecodingFailedException}, so that the worker can route it through the usual failure
     * handling path.
     *
     * @param fetchSize best-effort hint about how many messages can be received in one call
     *
     * @throws TransportException if there is an issue communicating with the transport
     */
    Iterable<Envelope> get(int fetchSize);

    /** Receives one message, or a small number of them. */
    default Iterable<Envelope> get() {
        return get(1);
    }

    /**
     * Acknowledges that the passed message was handled.
     *
     * @throws TransportException if there is an issue communicating with the transport
     */
    void ack(Envelope envelope);

    /**
     * Called when handling the message failed and it should not be retried.
     *
     * @throws TransportException if there is an issue communicating with the transport
     */
    void reject(Envelope envelope);
}
