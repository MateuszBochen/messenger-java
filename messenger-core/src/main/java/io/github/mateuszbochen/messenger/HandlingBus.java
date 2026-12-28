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

import io.github.mateuszbochen.messenger.exception.LogicException;
import io.github.mateuszbochen.messenger.stamp.HandledStamp;
import io.github.mateuszbochen.messenger.stamp.Stamp;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Leverages a message bus to expect a single, synchronous message handling and return its result.
 *
 * <p>This is useful for both synchronous command and query buses, the last one usually returning the handler result.
 */
public final class HandlingBus {

    private final MessageBus messageBus;

    public HandlingBus(MessageBus messageBus) {
        this.messageBus = Objects.requireNonNull(messageBus);
    }

    /**
     * Dispatches the given message, expecting it to be handled by a single handler, and returns the value that handler returned.
     *
     * @param message the message or the message pre-wrapped in an envelope
     *
     * @throws LogicException when the message was not handled by exactly one handler
     */
    @SuppressWarnings("unchecked")
    public <R> R handle(Object message, Stamp... stamps) {
        Envelope envelope = messageBus.dispatch(message, stamps);
        List<HandledStamp> handledStamps = envelope.all(HandledStamp.class);
        String type = envelope.getMessage().getClass().getName();

        if (handledStamps.isEmpty()) {
            throw new LogicException("Message of type \"%s\" was handled zero times. Exactly one handler is expected when using HandlingBus.handle().".formatted(type));
        }
        if (handledStamps.size() > 1) {
            throw new LogicException("Message of type \"%s\" was handled multiple times. Only one handler is expected when using HandlingBus.handle(), got %d: %s.".formatted(
                type, handledStamps.size(), handledStamps.stream().map(stamp -> '"' + stamp.handlerName() + '"').collect(Collectors.joining(", "))));
        }

        return (R) handledStamps.get(0).result();
    }
}
