/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.transport.serialization;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.exception.MessageDecodingFailedException;

/** Encodes envelopes for transports and decodes them back. It is shared between threads. */
public interface MessageSerializer {

    /**
     * Decodes an envelope and its message from an encoded form. {@code NonSendableStamp}s must not be decoded.
     *
     * <p>On failure, implementations should return an envelope that wraps a {@link MessageDecodingFailedException} and contains the stamps they
     * could decode: the worker needs these stamps to count the retries of the message. Throwing the exception is supported too, but the stamps
     * of the message are then lost, and the message is sent to the failure transport without being retried.
     */
    Envelope decode(EncodedEnvelope encodedEnvelope);

    /** Encodes an envelope content (message and stamps) to a common format understandable by transports, without its {@code NonSendableStamp}s. */
    EncodedEnvelope encode(Envelope envelope);
}
