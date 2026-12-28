/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger;

import io.github.mateuszbochen.messenger.exception.MessengerException;
import io.github.mateuszbochen.messenger.stamp.Stamp;

import java.util.Collection;
import java.util.List;

/** Dispatches messages through a stack of middleware. */
public interface MessageBus {

    /**
     * Dispatches the given message.
     *
     * @param message the message or the message pre-wrapped in an {@link Envelope}
     * @param stamps  the stamps to add to the envelope
     *
     * @return the envelope, with the stamps added by the middleware
     *
     * @throws MessengerException when the message cannot be dispatched, {@code HandlerFailedException} when a handler failed
     */
    Envelope dispatch(Object message, Collection<? extends Stamp> stamps);

    /** Same as {@link #dispatch(Object, Collection)}. */
    default Envelope dispatch(Object message, Stamp... stamps) {
        return dispatch(message, List.of(stamps));
    }
}
