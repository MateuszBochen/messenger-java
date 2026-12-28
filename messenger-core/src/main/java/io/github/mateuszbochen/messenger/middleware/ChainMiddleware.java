/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.middleware;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.MessageBus;
import io.github.mateuszbochen.messenger.exception.LogicException;
import io.github.mateuszbochen.messenger.exception.MessengerException;
import io.github.mateuszbochen.messenger.stamp.BusNameStamp;
import io.github.mateuszbochen.messenger.stamp.ChainStamp;
import io.github.mateuszbochen.messenger.stamp.DispatchAfterCurrentBusStamp;
import io.github.mateuszbochen.messenger.stamp.DispatchOnFailureStamp;
import io.github.mateuszbochen.messenger.stamp.NoAutoAckStamp;
import io.github.mateuszbochen.messenger.stamp.NonSendableStamp;
import io.github.mateuszbochen.messenger.stamp.ReceivedStamp;
import io.github.mateuszbochen.messenger.stamp.SentStamp;
import io.github.mateuszbochen.messenger.stamp.Stamp;
import io.github.mateuszbochen.messenger.stamp.TransportNamesStamp;
import io.github.mateuszbochen.messenger.stamp.TrustStamp;
import io.github.mateuszbochen.messenger.transport.SendersLocator;

import java.util.ArrayList;
import java.util.List;

/**
 * Dispatches the next message of a {@link ChainStamp} once the current message is handled.
 *
 * <p>The next message is dispatched with a {@link DispatchAfterCurrentBusStamp}: it is handled after the current message, outside a
 * transaction opened for it. While an inbox records the current message, the next message must be sent to a transport that has an outbox.
 * The remaining messages travel with it in a new ChainStamp, so a chain continues from where it stopped when a failed step is retried.
 * When an envelope carries several ChainStamps, their messages form one sequence, in stamp order.
 *
 * <p>When the current message was received from a transport, a next message without a transport of its own, from the routing or from a
 * {@link TransportNamesStamp}, is sent to that transport, so that each step is retried on its own. It is handled in this process when that
 * transport is not a sender.
 *
 * <p>The next message is dispatched without non-sendable stamps, and as untrusted when the current message is not trusted. It gets the
 * {@link DispatchOnFailureStamp} of the current message unless it carries its own, so that a chain dispatches its failure message once,
 * whichever step fails.
 *
 * <p>The returned envelope keeps the chain stamps, so that a message retried because its next step could not be dispatched dispatches that
 * step again. A message handled by a batch handler cannot open a chain: the batch processes the message after the handler returned.
 */
public final class ChainMiddleware implements Middleware {

    private final MessageBus bus;
    private final SendersLocator sendersLocator;

    public ChainMiddleware(MessageBus bus, SendersLocator sendersLocator) {
        this.bus = bus;
        this.sendersLocator = sendersLocator;
    }

    @Override
    public Envelope handle(Envelope envelope, MiddlewareStack stack) {
        int sentStamps = envelope.all(SentStamp.class).size();
        envelope = stack.next().handle(envelope, stack);

        List<Object> messages = new ArrayList<>();
        envelope.all(ChainStamp.class).forEach(stamp -> messages.addAll(stamp.messages()));
        // a message sent by this dispatch, including a received message that a worker sends again, starts its next step where it is handled
        if (messages.isEmpty() || envelope.all(SentStamp.class).size() > sentStamps) {
            return envelope;
        }
        NoAutoAckStamp noAutoAckStamp = envelope.last(NoAutoAckStamp.class);
        if (noAutoAckStamp != null) {
            throw new LogicException("A message handled by the batch handler \"%s\" cannot carry a \"%s\".".formatted(noAutoAckStamp.handlerDescriptor().getName(), ChainStamp.class.getName()));
        }

        Envelope next = Envelope.wrap(messages.remove(0)).withoutStampsOfType(NonSendableStamp.class).with(new DispatchAfterCurrentBusStamp());
        if (!messages.isEmpty()) {
            next = next.with(new ChainStamp(messages));
        }
        next = inherit(next, envelope, BusNameStamp.class);
        next = inherit(next, envelope, DispatchOnFailureStamp.class);
        if (!TrustStamp.isEnvelopeTrusted(envelope)) {
            next = next.with(TrustStamp.untrusted());
        }
        ReceivedStamp receivedStamp = envelope.last(ReceivedStamp.class);
        if (receivedStamp != null) {
            next = sendToTransport(next, receivedStamp.transportName());
        }
        bus.dispatch(next);

        return envelope;
    }

    private static Envelope inherit(Envelope envelope, Envelope from, Class<? extends Stamp> stampClass) {
        Stamp stamp = from.last(stampClass);

        return stamp == null || envelope.has(stampClass) ? envelope : envelope.with(stamp);
    }

    /** Sends the next message to the given transport when it has no transport of its own. */
    private Envelope sendToTransport(Envelope next, String transportName) {
        if (next.has(TransportNamesStamp.class) || !sendersLocator.getSenders(next).isEmpty()) {
            return next;
        }
        Envelope routed = next.with(TransportNamesStamp.of(transportName));
        try {
            return sendersLocator.getSenders(routed).isEmpty() ? next : routed;
        } catch (MessengerException e) {
            // the transport is not a sender
            return next;
        }
    }
}
