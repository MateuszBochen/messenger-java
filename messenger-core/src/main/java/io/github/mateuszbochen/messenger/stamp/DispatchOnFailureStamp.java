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

import io.github.mateuszbochen.messenger.Envelope;

import java.util.Objects;

/**
 * Names the message to dispatch when the current message fails for good.
 *
 * <p>The failure message is dispatched with a {@link FailedMessageStamp} holding the message that failed, and an
 * {@link ErrorDetailsStamp} describing the error. It takes the place of the failure transport: the message is sent to a failure
 * transport only when its failure message cannot be dispatched.
 */
public final class DispatchOnFailureStamp implements Stamp {

    private final Object message;

    /** @param message the message, or a message pre-wrapped in an envelope */
    public DispatchOnFailureStamp(Object message) {
        // the message travels inside another envelope, which does not strip these stamps for it
        this.message = message instanceof Envelope envelope ? envelope.withoutStampsOfType(NonSendableStamp.class) : Objects.requireNonNull(message);
    }

    /** Returns a message or an envelope. */
    public Object message() {
        return message;
    }
}
