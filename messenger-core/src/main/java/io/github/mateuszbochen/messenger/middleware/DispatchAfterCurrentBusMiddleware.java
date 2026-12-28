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
import io.github.mateuszbochen.messenger.exception.DelayedMessageHandlingException;
import io.github.mateuszbochen.messenger.exception.HandlerFailedException;
import io.github.mateuszbochen.messenger.exception.LogicException;
import io.github.mateuszbochen.messenger.stamp.DispatchAfterCurrentBusStamp;
import io.github.mateuszbochen.messenger.stamp.HandledStamp;
import io.github.mateuszbochen.messenger.transport.OutboxSender;
import io.github.mateuszbochen.messenger.transport.Sender;
import io.github.mateuszbochen.messenger.transport.SendersLocator;
import io.github.mateuszbochen.messenger.util.Throwables;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.List;

/**
 * Allows messages to be handled after the current bus is finished.
 *
 * <p>Messages dispatched from a handler with a {@link DispatchAfterCurrentBusStamp} are handled once the current message is fully handled.
 * For instance, using this middleware before one that opens a transaction means that such messages are handled after the transaction has
 * been committed. "Current" is per thread: a message dispatched from another thread is not nested.
 *
 * <p>While an inbox records the current message, a message sent only to outboxes is dispatched at once, since the outbox forwards it after
 * the transaction is committed. Any other message is refused: the inbox commits its record before such a message is dispatched, so when that
 * dispatch fails, a retry would skip the handlers and the message would be lost.
 *
 * <p>Share one instance between the buses, so that they share the current message too.
 */
public class DispatchAfterCurrentBusMiddleware implements Middleware {

    private record QueuedEnvelope(Envelope envelope, MiddlewareStack stack) {
    }

    private static final class RootDispatch {
        private final Deque<QueuedEnvelope> queue = new ArrayDeque<>();
        /** The name of the transport whose inbox records the message of the root dispatch, or null. */
        private String inboxTransportName;

        /** Drops the messages queued since the queue had the given size, and tells whether there were some. */
        private boolean truncate(int size) {
            boolean dropped = queue.size() > size;
            while (queue.size() > size) {
                queue.removeLast();
            }

            return dropped;
        }
    }

    private final SendersLocator sendersLocator;
    private final InboxMiddleware inboxMiddleware;
    private final ThreadLocal<RootDispatch> running = new ThreadLocal<>();

    public DispatchAfterCurrentBusMiddleware() {
        this(null, null);
    }

    /** Both parameters are only needed when some transports have an inbox. */
    public DispatchAfterCurrentBusMiddleware(SendersLocator sendersLocator, InboxMiddleware inboxMiddleware) {
        this.sendersLocator = sendersLocator;
        this.inboxMiddleware = inboxMiddleware;
    }

    @Override
    public Envelope handle(Envelope envelope, MiddlewareStack stack) {
        RootDispatch root = running.get();
        if (envelope.has(DispatchAfterCurrentBusStamp.class)) {
            if (root != null) {
                if (root.inboxTransportName == null) {
                    root.queue.add(new QueuedEnvelope(envelope.withoutAll(DispatchAfterCurrentBusStamp.class), stack));

                    return envelope;
                }
                if (!isSentToOutboxesOnly(envelope)) {
                    throw new LogicException(("Cannot dispatch message \"%s\" after the current message. The inbox of the \"%s\" transport records the current message in a database transaction. "
                        + "A message dispatched after that transaction would be lost if its dispatch failed. Send that message to a transport that has an outbox. "
                        + "Or dispatch the message without \"%s\", to handle it in the same transaction.").formatted(envelope.getMessage().getClass().getName(), root.inboxTransportName, DispatchAfterCurrentBusStamp.class.getName()));
                }
            }
            envelope = envelope.withoutAll(DispatchAfterCurrentBusStamp.class);
        }

        return root == null ? handleRoot(envelope, stack) : handleNested(root, envelope, stack);
    }

    /** Handles a message dispatched from inside the main bus handling, without the stamp, like normal. */
    private static Envelope handleNested(RootDispatch root, Envelope envelope, MiddlewareStack stack) {
        int size = root.queue.size();
        try {
            return stack.next().handle(envelope, stack);
        } catch (Throwable e) {
            // drop the messages queued by the failed dispatch, they were likely dependent on it
            if (root.truncate(size)) {
                throw withoutHandledStamps(e);
            }
            throw e;
        }
    }

    private Envelope handleRoot(Envelope envelope, MiddlewareStack stack) {
        RootDispatch root = new RootDispatch();
        root.inboxTransportName = inboxMiddleware == null ? null : inboxMiddleware.getConsumer(envelope);
        running.set(root);
        try {
            Envelope returnedEnvelope;
            try {
                returnedEnvelope = stack.next().handle(envelope, stack);
            } catch (Throwable e) {
                if (root.truncate(0)) {
                    throw withoutHandledStamps(e);
                }
                throw e;
            }
            root.inboxTransportName = null;

            // the root dispatch is finished: dispatch the stored messages, and the ones they store in turn
            List<Throwable> exceptions = new ArrayList<>();
            while (!root.queue.isEmpty()) {
                QueuedEnvelope queued = root.queue.removeFirst();
                int size = root.queue.size();
                try {
                    queued.stack().next().handle(queued.envelope(), queued.stack());
                } catch (Throwable e) {
                    Throwables.rethrowIfFatal(e);
                    exceptions.add(e);
                    root.truncate(size);
                }
            }
            if (!exceptions.isEmpty()) {
                throw new DelayedMessageHandlingException(exceptions, returnedEnvelope);
            }

            return returnedEnvelope;
        } finally {
            running.remove();
        }
    }

    /** A retry must run again the handlers that succeeded, so that they dispatch the dropped messages again. */
    private static RuntimeException withoutHandledStamps(Throwable e) {
        throw Throwables.sneakyThrow(e instanceof HandlerFailedException failure
            ? new HandlerFailedException(failure.getEnvelope().withoutAll(HandledStamp.class), failure.getWrappedExceptions()) : e);
    }

    private boolean isSentToOutboxesOnly(Envelope envelope) {
        Collection<Sender> senders = sendersLocator == null ? List.of() : sendersLocator.getSenders(envelope).values();

        return !senders.isEmpty() && senders.stream().allMatch(OutboxSender.class::isInstance);
    }
}
