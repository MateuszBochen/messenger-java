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

import io.github.mateuszbochen.messenger.exception.HandlerFailedException;
import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import io.github.mateuszbochen.messenger.exception.MessageDecodingFailedException;
import io.github.mateuszbochen.messenger.middleware.Middleware;
import io.github.mateuszbochen.messenger.middleware.StackMiddleware;
import io.github.mateuszbochen.messenger.stamp.ReceivedStamp;
import io.github.mateuszbochen.messenger.stamp.Stamp;
import io.github.mateuszbochen.messenger.util.Throwables;

import java.util.Collection;
import java.util.List;
import java.util.stream.Collectors;

/** The message bus that runs a list of middleware. It holds no state per message, so it can be shared between threads. */
public class DefaultMessageBus implements MessageBus {

    private final List<Middleware> middleware;
    private final List<Class<?>> messageTypes;
    private final boolean unwrapExceptions;

    public DefaultMessageBus(Middleware... middleware) {
        this(List.of(middleware));
    }

    public DefaultMessageBus(List<? extends Middleware> middleware) {
        this(middleware, List.of(), false);
    }

    /**
     * @param messageTypes     the types of the messages the application can dispatch on this bus, any type when empty
     * @param unwrapExceptions whether the application gets the exception of the failing handler instead of a {@link HandlerFailedException};
     *                         a checked exception is then thrown as it is, although {@code dispatch()} does not declare it
     */
    public DefaultMessageBus(List<? extends Middleware> middleware, Collection<Class<?>> messageTypes, boolean unwrapExceptions) {
        this.middleware = List.copyOf(middleware);
        this.messageTypes = List.copyOf(messageTypes);
        this.unwrapExceptions = unwrapExceptions;
    }

    @Override
    public Envelope dispatch(Object message, Collection<? extends Stamp> stamps) {
        Envelope envelope = Envelope.wrap(message, stamps);
        // a received message is left alone: a decoding failure reaches the bus as a placeholder, and the worker needs the HandlerFailedException
        boolean fromApplication = !envelope.has(ReceivedStamp.class);

        if (fromApplication && !messageTypes.isEmpty() && !(envelope.getMessage() instanceof MessageDecodingFailedException) && !isDispatchable(envelope.getMessage())) {
            throw new InvalidArgumentException("This bus only dispatches messages of type \"%s\", \"%s\" given.".formatted(
                messageTypes.stream().map(Class::getName).collect(Collectors.joining("\" or \"")), envelope.getMessage().getClass().getName()));
        }

        StackMiddleware stack = new StackMiddleware(middleware);
        try {
            return stack.next().handle(envelope, stack);
        } catch (HandlerFailedException e) {
            if (fromApplication && unwrapExceptions && e.getWrappedExceptions().size() == 1) {
                throw Throwables.sneakyThrow(e.getWrappedExceptions().values().iterator().next());
            }
            throw e;
        }
    }

    private boolean isDispatchable(Object message) {
        return messageTypes.stream().anyMatch(type -> type.isInstance(message));
    }
}
