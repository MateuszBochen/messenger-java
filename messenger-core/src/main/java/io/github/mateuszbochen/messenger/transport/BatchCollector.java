/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.transport;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.MessageBus;
import io.github.mateuszbochen.messenger.event.EventDispatcher;
import io.github.mateuszbochen.messenger.event.MessageSentToTransportsEvent;
import io.github.mateuszbochen.messenger.exception.BatchSendFailedException;
import io.github.mateuszbochen.messenger.stamp.BatchStamp;
import io.github.mateuszbochen.messenger.stamp.SentStamp;
import io.github.mateuszbochen.messenger.stamp.Stamp;
import io.github.mateuszbochen.messenger.util.Throwables;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/** Internal: dispatches the messages of a batch, deferring their sending until the batch is flushed. */
public final class BatchCollector implements MessageBus {

    private record Pending(Envelope envelope, Map<String, Sender> senders, EventDispatcher eventDispatcher) {
    }

    private record Batch(Sender sender, String alias, List<Integer> indexes) {
    }

    private record Target(String alias, Sender sender) {
        @Override
        public boolean equals(Object other) {
            return other instanceof Target target && sender == target.sender && alias.equals(target.alias);
        }

        @Override
        public int hashCode() {
            return 31 * alias.hashCode() + System.identityHashCode(sender);
        }
    }

    private final MessageBus bus;
    private volatile boolean closed;
    private int nextId;
    private final TreeMap<Integer, Envelope> envelopes = new TreeMap<>();
    private final Map<Integer, Pending> pending = new LinkedHashMap<>();
    private final Map<Integer, List<Consumer<Throwable>>> failureCallbacks = new HashMap<>();

    public BatchCollector(MessageBus bus) {
        this.bus = bus;
    }

    @Override
    public Envelope dispatch(Object message, Collection<? extends Stamp> stamps) {
        if (closed) {
            return bus.dispatch(message, stamps);
        }
        int id = nextId++;
        List<Stamp> batchStamps = new ArrayList<>(stamps);
        batchStamps.add(new BatchStamp(this, id));
        Envelope envelope;
        try {
            envelope = bus.dispatch(message, batchStamps);
        } catch (Throwable e) {
            pending.remove(id);
            fail(id, null);
            throw e;
        }
        envelope = envelope.withoutAll(BatchStamp.class);
        envelopes.put(id, envelope);

        return envelope;
    }

    public boolean defer(int id, Envelope envelope, Map<String, Sender> senders, EventDispatcher eventDispatcher) {
        if (closed) {
            return false;
        }
        pending.put(id, new Pending(envelope, senders, eventDispatcher));

        return true;
    }

    public void onFailure(int id, Consumer<Throwable> callback) {
        if (pending.containsKey(id)) {
            failureCallbacks.computeIfAbsent(id, key -> new ArrayList<>()).add(callback);
        }
    }

    /** Drops the deferred messages. */
    public void abort() {
        List.copyOf(pending.keySet()).forEach(id -> fail(id, null));
        pending.clear();
    }

    public void close() {
        closed = true;
    }

    /**
     * Sends the deferred messages in batches, preserving the sender order of each message.
     *
     * @return the envelopes, in the order the messages were dispatched
     */
    public List<Envelope> flush() {
        TreeMap<Integer, Envelope> results = new TreeMap<>();
        Map<Integer, Pending> pendingByIndex = new LinkedHashMap<>();
        Map<Integer, Integer> ids = new HashMap<>();
        List<Batch> batches = new ArrayList<>();
        Map<Target, Integer> lastBatch = new HashMap<>();
        int index = -1;
        // a message whose dispatch threw has an id but no envelope, so positions in the returned list are counted apart
        for (Map.Entry<Integer, Envelope> entry : envelopes.entrySet()) {
            results.put(++index, entry.getValue());
            Pending message = pending.get(entry.getKey());
            if (message == null) {
                continue;
            }
            ids.put(index, entry.getKey());
            pendingByIndex.put(index, message);
            results.put(index, message.envelope().withoutAll(BatchStamp.class));
            int previousBatch = -1;
            for (Map.Entry<String, Sender> sender : message.senders().entrySet()) {
                Target target = new Target(sender.getKey(), sender.getValue());
                // reusing an earlier batch would send this message before its preceding sender succeeded
                if (lastBatch.getOrDefault(target, -1) <= previousBatch) {
                    lastBatch.put(target, batches.size());
                    batches.add(new Batch(sender.getValue(), sender.getKey(), new ArrayList<>()));
                }
                previousBatch = lastBatch.get(target);
                batches.get(previousBatch).indexes().add(index);
            }
        }

        TreeMap<Integer, Throwable> exceptions = new TreeMap<>();
        for (Batch batch : batches) {
            send(batch, results, exceptions);
        }

        try {
            pendingByIndex.forEach((i, message) -> {
                if (!exceptions.containsKey(i)) {
                    message.eventDispatcher().dispatch(new MessageSentToTransportsEvent(results.get(i), message.senders()));
                }
            });
        } finally {
            exceptions.forEach((i, e) -> fail(ids.get(i), e));
        }
        if (!exceptions.isEmpty()) {
            results.keySet().removeAll(exceptions.keySet());
            throw new BatchSendFailedException(results, exceptions);
        }

        return List.copyOf(results.values());
    }

    private static void send(Batch batch, Map<Integer, Envelope> results, Map<Integer, Throwable> exceptions) {
        Map<Integer, Envelope> envelopes = new LinkedHashMap<>();
        for (int index : batch.indexes()) {
            // like when sending a single message, a message that failed is not sent to its next transports
            if (!exceptions.containsKey(index)) {
                envelopes.put(index, results.get(index).with(new SentStamp(batch.sender().getClass().getName(), batch.alias())));
            }
        }
        if (envelopes.isEmpty()) {
            return;
        }
        try {
            results.putAll(batch.sender() instanceof BatchSender batchSender ? batchSender.sendBatch(envelopes) : sendOneByOne(batch.sender(), envelopes));
        } catch (BatchSendFailedException e) {
            results.putAll(e.getEnvelopes());
            e.getExceptions().forEach(exceptions::putIfAbsent);
        } catch (Throwable e) {
            Throwables.rethrowIfFatal(e);
            envelopes.keySet().forEach(index -> exceptions.putIfAbsent(index, e));
        }
    }

    private static Map<Integer, Envelope> sendOneByOne(Sender sender, Map<Integer, Envelope> envelopes) {
        Map<Integer, Envelope> sent = new LinkedHashMap<>();
        Map<Integer, Throwable> failed = new LinkedHashMap<>();
        for (Map.Entry<Integer, Envelope> entry : envelopes.entrySet()) {
            try {
                sent.put(entry.getKey(), sender.send(entry.getValue()));
            } catch (Throwable e) {
                Throwables.rethrowIfFatal(e);
                // the next messages are likely to fail the same way, like when the transport is down
                envelopes.keySet().stream().filter(index -> !sent.containsKey(index)).forEach(index -> failed.put(index, e));
                throw new BatchSendFailedException(sent, failed);
            }
        }

        return sent;
    }

    private void fail(int id, Throwable exception) {
        List<Consumer<Throwable>> callbacks = failureCallbacks.remove(id);
        if (callbacks == null) {
            return;
        }
        for (Consumer<Throwable> callback : callbacks) {
            try {
                callback.accept(exception);
            } catch (RuntimeException e) {
                // preserve the original exception
                if (exception != null && exception != e) {
                    exception.addSuppressed(e);
                }
            }
        }
    }
}
