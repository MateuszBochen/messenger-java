/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.exception;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.transport.serialization.EncodedEnvelope;

import java.util.Map;

/**
 * Tells that a message cannot be decoded.
 *
 * <p>Serializers return it as the message of an envelope, so that the failure goes through the usual retries and failure transport.
 */
public class MessageDecodingFailedException extends InvalidArgumentException {

    private final transient EncodedEnvelope encodedEnvelope;

    public MessageDecodingFailedException(String message, Throwable cause) {
        this(message, cause, new EncodedEnvelope("", Map.of()));
    }

    public MessageDecodingFailedException(String message, Throwable cause, EncodedEnvelope encodedEnvelope) {
        super(message, cause);
        this.encodedEnvelope = encodedEnvelope;
    }

    public static Envelope wrap(EncodedEnvelope encodedEnvelope, String message, Throwable cause) {
        return new Envelope(new MessageDecodingFailedException(message, cause, encodedEnvelope));
    }

    /** Returns what could not be decoded. */
    public EncodedEnvelope getEncodedEnvelope() {
        return encodedEnvelope;
    }
}
