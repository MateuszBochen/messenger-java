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

/** Sends messages to a transport. It is shared between threads. */
public interface Sender {

    /**
     * Sends the given envelope.
     *
     * <p>The sender can read different stamps for transport configuration, like delivery delay.
     *
     * @return the envelope, with a {@code TransportMessageIdStamp} if applicable
     */
    Envelope send(Envelope envelope);
}
