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

/** Holds the message whose failure caused the current message to be dispatched, see {@link DispatchOnFailureStamp}. */
public final class FailedMessageStamp implements Stamp {

    private final Object message;

    /** @param message the message that failed, or its envelope, of which only the message is kept */
    public FailedMessageStamp(Object message) {
        this.message = message instanceof Envelope envelope ? envelope.getMessage() : Objects.requireNonNull(message);
    }

    public Object message() {
        return message;
    }
}
