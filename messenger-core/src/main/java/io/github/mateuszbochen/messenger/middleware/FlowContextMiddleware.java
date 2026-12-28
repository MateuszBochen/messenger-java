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
import io.github.mateuszbochen.messenger.stamp.CausationStamp;
import io.github.mateuszbochen.messenger.stamp.CorrelationStamp;
import io.github.mateuszbochen.messenger.stamp.DispatchAfterCurrentBusStamp;
import io.github.mateuszbochen.messenger.stamp.MessageIdStamp;
import io.github.mateuszbochen.messenger.stamp.PropagatedStamp;
import io.github.mateuszbochen.messenger.stamp.ReceivedStamp;
import io.github.mateuszbochen.messenger.stamp.Stamp;
import io.github.mateuszbochen.messenger.util.Hashing;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Carries the context of the message being handled over to the messages dispatched while handling it.
 *
 * <p>A nested dispatch inherits the {@link PropagatedStamp}s of the message being handled, except for the stamp classes it already carries.
 * A received message is never enriched, but the messages its handler dispatches inherit its propagated stamps. One instance shared by several
 * buses propagates across them. The context is per thread: a handler that dispatches from another thread must copy the stamps on its own.
 *
 * <p>With identity stamps enabled, each message also gets a {@link MessageIdStamp}. A message that opens a flow gets a {@link CorrelationStamp}
 * built from that id, which the rest of the flow inherits. A message dispatched while another one is handled gets a {@link CausationStamp}
 * holding the id of that other message. Stamps already carried by the message are kept as they are.
 *
 * <p>This middleware must run after {@link DecodeFailedMessageMiddleware}, so that a replayed decoding failure keeps the identity of the message
 * it decodes to. It must run before {@link DispatchAfterCurrentBusMiddleware}, so that a message handled after the current bus is the context of
 * the messages its handler dispatches.
 */
public final class FlowContextMiddleware implements Middleware {

    private final Supplier<String> generateId;
    private final ThreadLocal<Deque<Envelope>> handling = new ThreadLocal<>();

    /** Propagates stamps without adding identity stamps. */
    public FlowContextMiddleware() {
        this(null);
    }

    /** Uses 32 random hexadecimal characters as message ids. */
    public static FlowContextMiddleware withIdentityStamps() {
        return new FlowContextMiddleware(Hashing::randomId);
    }

    /** @param generateId generates the message ids, or null to add no identity stamps */
    public FlowContextMiddleware(Supplier<String> generateId) {
        this.generateId = generateId;
    }

    @Override
    public Envelope handle(Envelope envelope, MiddlewareStack stack) {
        Envelope handled = handling.get() == null ? null : handling.get().peekLast();
        if (generateId != null) {
            envelope = addIdentityStamps(envelope, handled);
        }
        if (handled != null && !envelope.has(ReceivedStamp.class)) {
            envelope = propagate(envelope, handled);
        }
        if (envelope.has(DispatchAfterCurrentBusStamp.class)) {
            stack = new ResumableStack(stack);

            return stack.next().handle(envelope, stack);
        }

        return track(envelope, stack, stack.next());
    }

    /** Gives an envelope the {@link PropagatedStamp}s of another one, except for the stamp classes it already carries. */
    public static Envelope propagate(Envelope envelope, Envelope from) {
        for (Map.Entry<Class<? extends Stamp>, List<Stamp>> entry : from.all().entrySet()) {
            if (PropagatedStamp.class.isAssignableFrom(entry.getKey()) && !envelope.has(entry.getKey())) {
                envelope = envelope.with(entry.getValue());
            }
        }

        return envelope;
    }

    private Envelope addIdentityStamps(Envelope envelope, Envelope handled) {
        if (!envelope.has(MessageIdStamp.class)) {
            envelope = envelope.with(new MessageIdStamp(generateId.get()));
        }
        String messageId = envelope.last(MessageIdStamp.class).id();
        if (handled == null) {
            return envelope.has(CorrelationStamp.class) ? envelope : envelope.with(new CorrelationStamp(messageId));
        }
        MessageIdStamp cause = handled.last(MessageIdStamp.class);
        // a message dispatched again while it is handled, as the sync transport does, is not its own cause
        if (cause != null && !envelope.has(CausationStamp.class) && !cause.id().equals(messageId)) {
            envelope = envelope.with(new CausationStamp(cause.id()));
        }

        return envelope;
    }

    private Envelope track(Envelope envelope, MiddlewareStack stack, Middleware next) {
        Deque<Envelope> current = handling.get();
        if (current == null) {
            handling.set(current = new ArrayDeque<>());
        }
        current.addLast(envelope);
        try {
            return next.handle(envelope, stack);
        } finally {
            current.removeLast();
            if (current.isEmpty()) {
                handling.remove();
            }
        }
    }

    /**
     * Tracks the envelope each time the rest of the stack starts handling it, including when {@link DispatchAfterCurrentBusMiddleware}
     * resumes it after this middleware returned.
     */
    private final class ResumableStack implements MiddlewareStack, Middleware {

        private final MiddlewareStack stack;
        private Middleware next;
        private boolean tracking;

        private ResumableStack(MiddlewareStack stack) {
            this.stack = stack;
        }

        @Override
        public Middleware next() {
            Middleware middleware = stack.next();
            if (tracking) {
                return middleware;
            }
            next = middleware;

            return this;
        }

        @Override
        public Envelope handle(Envelope envelope, MiddlewareStack stack) {
            tracking = true;
            try {
                return track(envelope, stack, next);
            } finally {
                tracking = false;
            }
        }
    }
}
