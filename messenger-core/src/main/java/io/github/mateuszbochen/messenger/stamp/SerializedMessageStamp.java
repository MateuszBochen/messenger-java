/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.stamp;

import java.lang.ref.WeakReference;

/** Keeps the body a message was decoded from, so that sending the message again does not encode it again. */
public final class SerializedMessageStamp implements NonSendableStamp {

    private final String serializedMessage;
    private final Object origin;
    private final WeakReference<Object> message;

    public SerializedMessageStamp(String serializedMessage) {
        this(serializedMessage, null, null);
    }

    /**
     * @param origin  the serializer that decoded the message
     * @param message the message it decoded
     */
    public SerializedMessageStamp(String serializedMessage, Object origin, Object message) {
        this.serializedMessage = serializedMessage;
        this.origin = origin;
        this.message = new WeakReference<>(message);
    }

    public String serializedMessage() {
        return serializedMessage;
    }

    /** Tells whether the given serializer would produce this body for the message. */
    public boolean isReusable(Object serializer, Object message) {
        return origin == null || origin == serializer && this.message.get() == message;
    }
}
