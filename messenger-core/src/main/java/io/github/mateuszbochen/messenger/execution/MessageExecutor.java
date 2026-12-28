/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.execution;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.MessageBus;
import io.github.mateuszbochen.messenger.exception.HandlerFailedException;
import io.github.mateuszbochen.messenger.handler.HandlerDescriptor;
import io.github.mateuszbochen.messenger.stamp.AckStamp;
import io.github.mateuszbochen.messenger.stamp.FlushBatchHandlersStamp;
import io.github.mateuszbochen.messenger.stamp.HandledStamp;
import io.github.mateuszbochen.messenger.stamp.NoAutoAckStamp;
import io.github.mateuszbochen.messenger.util.Throwables;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Internal: dispatches a received message, and tracks the outcomes that its batch handlers tell during and after the dispatch.
 *
 * <p>Several threads can execute messages at the same time. As they share the batch handlers, the batch flushed by one thread can hold messages
 * dispatched by the others.
 */
final class MessageExecutor {

    private record HeldAck(Execution execution, Ack ack) {
    }

    private final MessageBus bus;
    /** The outcomes told during the current dispatch of the thread for messages other than the dispatched one, which depend on that dispatch. */
    private final ThreadLocal<List<HeldAck>> heldAcks = new ThreadLocal<>();

    MessageExecutor(MessageBus bus) {
        this.bus = bus;
    }

    void execute(Envelope envelope, ExecutionCallback callback) {
        Execution execution = new Execution(callback);
        Envelope handled;
        heldAcks.set(new ArrayList<>());
        try {
            handled = bus.dispatch(envelope.with(new AckStamp(execution::acknowledge, execution::deferFlush)));
        } catch (Throwable e) {
            releaseHeldAcks(true);
            Throwables.rethrowIfFatal(e);
            Throwable error = e instanceof HandlerFailedException failure && failure.getEnvelope().has(NoAutoAckStamp.class) ? flushBatchHandlers(failure, execution) : e;
            // when the bus throws, its exception wins over the outcomes told during the dispatch
            execution.finish(null);
            callback.onHandled(envelope, execution::isAcknowledged, error);

            return;
        }
        releaseHeldAcks(false);

        Ack ack = execution.finish(handled.withoutAll(AckStamp.class));
        if (ack != null) {
            callback.onAcknowledged(ack);
        }
        if (!execution.flushes.isEmpty()) {
            heldAcks.set(new ArrayList<>());
            boolean failed = false;
            try {
                bus.dispatch(handled.withoutAll(AckStamp.class).withoutAll(NoAutoAckStamp.class).with(new FlushBatchHandlersStamp(true)).with(execution.flushes));
            } catch (Throwable e) {
                Throwables.rethrowIfFatal(e);
                // the messages that the batch didn't settle wait for the next flush of the worker
                failed = true;
            } finally {
                releaseHeldAcks(failed);
            }
        }
        callback.onHandled(handled, execution::isAcknowledged, null);
    }

    /**
     * Flushes the batch handlers that still have a failed message in their batch, in a dispatch of their own.
     *
     * <p>Their work for other messages then doesn't depend on the failed dispatch, and their outcome joins the failure.
     */
    private HandlerFailedException flushBatchHandlers(HandlerFailedException e, Execution execution) {
        Envelope envelope = e.getEnvelope();
        Map<String, Throwable> exceptions = new LinkedHashMap<>(e.getWrappedExceptions());
        execution.clearAcks();
        heldAcks.set(new ArrayList<>());
        boolean failed = false;
        try {
            bus.dispatch(envelope.withoutAll(AckStamp.class).with(new FlushBatchHandlersStamp(true)));
        } catch (Throwable flushError) {
            Throwables.rethrowIfFatal(flushError);
            // the failed flush may have undone what the batch did, so a retry runs it again
            failed = true;
            execution.clearAcks();
            if (flushError instanceof HandlerFailedException failure) {
                failure.getWrappedExceptions().forEach(exceptions::putIfAbsent);
            } else {
                exceptions.putIfAbsent("flush", flushError);
            }
        } finally {
            releaseHeldAcks(failed);
        }

        Set<String> pending = envelope.all(NoAutoAckStamp.class).stream().map(stamp -> stamp.handlerDescriptor().getName()).collect(Collectors.toSet());
        List<HandledStamp> stamps = new ArrayList<>(envelope.all(HandledStamp.class));
        stamps.removeIf(stamp -> pending.contains(stamp.handlerName()));
        for (Ack ack : execution.getAcks()) {
            if (ack.error() == null) {
                stamps.add(ack.envelope().last(HandledStamp.class));
            } else if (ack.error() instanceof HandlerFailedException failure) {
                failure.getWrappedExceptions().forEach(exceptions::putIfAbsent);
            }
        }

        return new HandlerFailedException(envelope.withoutAll(HandledStamp.class).with(stamps), exceptions);
    }

    private void releaseHeldAcks(boolean dispatchFailed) {
        List<HeldAck> held = heldAcks.get();
        heldAcks.remove();
        held.forEach(item -> item.execution().deliver(dispatchFailed ? item.ack().failBecauseOfFlushingDispatch() : item.ack()));
    }

    private final class Execution {

        private final ExecutionCallback callback;
        private final Thread thread = Thread.currentThread();
        private final List<NoAutoAckStamp> flushes = new ArrayList<>();
        private boolean dispatching = true;
        private List<Ack> acks = new ArrayList<>();
        /** The dispatched envelope while the message waits for the outcomes of its batch handlers, else null. */
        private Envelope waiting;
        private volatile boolean acknowledged;

        private Execution(ExecutionCallback callback) {
            this.callback = callback;
        }

        private boolean isAcknowledged() {
            return acknowledged;
        }

        private void deferFlush(HandlerDescriptor descriptor) {
            flushes.add(new NoAutoAckStamp(descriptor));
        }

        private void acknowledge(Envelope envelope, Throwable error) {
            Ack ack = new Ack(envelope, error, this::combine);
            List<HeldAck> held = heldAcks.get();
            if (held == null || Thread.currentThread() == thread && isDispatching()) {
                deliver(ack);
            } else {
                held.add(new HeldAck(this, ack));
            }
        }

        private void deliver(Ack ack) {
            synchronized (this) {
                if (dispatching) {
                    acks.add(ack);

                    return;
                }
            }
            callback.onAcknowledged(ack);
        }

        private synchronized boolean isDispatching() {
            return dispatching;
        }

        private synchronized void clearAcks() {
            acks.clear();
        }

        private synchronized List<Ack> getAcks() {
            return List.copyOf(acks);
        }

        /** @return the outcome of the message when all its batch handlers told theirs during the dispatch, else null */
        private synchronized Ack finish(Envelope handled) {
            dispatching = false;
            List<Ack> received = acks;
            acks = new ArrayList<>();
            if (handled == null || received.isEmpty() && !handled.has(NoAutoAckStamp.class)) {
                return null;
            }
            waiting = handled;
            Ack result = null;
            for (Ack ack : received) {
                result = combine(ack);
            }

            return result == null ? null : new Ack(result.envelope(), result.error(), null);
        }

        /** Combines the outcomes that the batch handlers of a message told, once they all did. */
        private synchronized Ack combine(Ack ack) {
            if (waiting == null) {
                return null;
            }
            acks.add(ack);

            Set<String> pending = new HashSet<>();
            Map<String, HandledStamp> handledStamps = new LinkedHashMap<>();
            waiting.all(HandledStamp.class).forEach(stamp -> handledStamps.put(stamp.handlerName(), stamp));
            for (NoAutoAckStamp stamp : waiting.all(NoAutoAckStamp.class)) {
                pending.add(stamp.handlerDescriptor().getName());
                handledStamps.remove(stamp.handlerDescriptor().getName());
            }
            Map<String, Throwable> exceptions = new LinkedHashMap<>();
            for (Ack received : acks) {
                HandledStamp stamp = received.envelope().last(HandledStamp.class);
                if (received.error() instanceof HandlerFailedException failure) {
                    pending.removeAll(failure.getWrappedExceptions().keySet());
                    exceptions.putAll(failure.getWrappedExceptions());
                } else if (received.error() != null) {
                    // an error that isn't tied to a batch handler gives the message its outcome
                    pending.clear();
                    exceptions.put("error " + exceptions.size(), received.error());
                } else if (stamp != null) {
                    pending.remove(stamp.handlerName());
                    handledStamps.put(stamp.handlerName(), stamp);
                }
            }
            if (!pending.isEmpty()) {
                return null;
            }

            Envelope envelope = waiting.withoutAll(NoAutoAckStamp.class).withoutAll(HandledStamp.class).with(handledStamps.values());
            Ack result = acks.size() == 1 ? acks.get(0) : new Ack(envelope, exceptions.isEmpty() ? null : new HandlerFailedException(envelope, exceptions), null);
            waiting = null;
            acks = new ArrayList<>();
            acknowledged = true;

            return result;
        }
    }
}
