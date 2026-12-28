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

import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import io.github.mateuszbochen.messenger.stamp.BusNameStamp;
import io.github.mateuszbochen.messenger.stamp.Stamp;
import io.github.mateuszbochen.messenger.util.ServiceLocator;
import io.github.mateuszbochen.messenger.worker.Worker;

import java.util.Collection;

/**
 * Bus of buses that is routable using a {@link BusNameStamp}.
 *
 * <p>This is useful when passed to a {@link Worker}: messages received from the transport can be sent to the correct bus.
 */
public class RoutableMessageBus implements MessageBus {

    private final ServiceLocator<MessageBus> buses;
    private final MessageBus fallbackBus;

    public RoutableMessageBus(ServiceLocator<MessageBus> buses) {
        this(buses, null);
    }

    /** @param fallbackBus the bus for the envelopes without a {@link BusNameStamp}, or null to refuse them */
    public RoutableMessageBus(ServiceLocator<MessageBus> buses, MessageBus fallbackBus) {
        this.buses = buses;
        this.fallbackBus = fallbackBus;
    }

    @Override
    public Envelope dispatch(Object message, Collection<? extends Stamp> stamps) {
        if (!(message instanceof Envelope envelope)) {
            throw new InvalidArgumentException("Messages passed to RoutableMessageBus.dispatch() must be inside an Envelope.");
        }
        BusNameStamp busNameStamp = envelope.last(BusNameStamp.class);
        if (busNameStamp == null) {
            if (fallbackBus == null) {
                throw new InvalidArgumentException("Envelope is missing a BusNameStamp and no fallback message bus is configured on RoutableMessageBus.");
            }

            return fallbackBus.dispatch(envelope, stamps);
        }

        return getMessageBus(busNameStamp.busName()).dispatch(envelope, stamps);
    }

    public MessageBus getMessageBus(String busName) {
        if (!buses.has(busName)) {
            throw new InvalidArgumentException("Bus named \"%s\" does not exist.".formatted(busName));
        }

        return buses.get(busName);
    }
}
