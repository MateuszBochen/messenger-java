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
import io.github.mateuszbochen.messenger.exception.BatchSendFailedException;

import java.util.Map;

/** A sender that sends several envelopes with as few requests as its transport allows. */
public interface BatchSender extends Sender {

    /**
     * Sends the envelopes, split in as many requests as the transport requires.
     *
     * <p>A transport that cannot tell the id of each message does not add any {@code TransportMessageIdStamp}.
     *
     * @return the sent envelopes, with the keys of the given ones
     *
     * @throws BatchSendFailedException when some envelopes could not be sent, to tell which ones were;
     *                                  any other exception means that none of the envelopes was sent
     */
    Map<Integer, Envelope> sendBatch(Map<Integer, Envelope> envelopes);
}
