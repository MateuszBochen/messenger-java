/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.transport.memory;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.exception.LogicException;
import io.github.mateuszbochen.messenger.stamp.DelayStamp;
import io.github.mateuszbochen.messenger.stamp.ReceivedStamp;
import io.github.mateuszbochen.messenger.stamp.TransportMessageIdStamp;
import io.github.mateuszbochen.messenger.stamp.TrustStamp;
import io.github.mateuszbochen.messenger.transport.ListableReceiver;
import io.github.mateuszbochen.messenger.transport.MessageCountAware;
import io.github.mateuszbochen.messenger.transport.ReleasableReceiver;
import io.github.mateuszbochen.messenger.transport.Transport;
import io.github.mateuszbochen.messenger.transport.serialization.EncodedEnvelope;
import io.github.mateuszbochen.messenger.transport.serialization.MessageSerializer;

import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Transport that stays in memory. Useful for tests, and for workers that run inside the application when losing messages is acceptable.
 *
 * <p>A message returned by {@code get()} is not returned again until it is released, so several workers can share the transport.
 */
public class InMemoryTransport implements Transport, ListableReceiver, ReleasableReceiver, MessageCountAware {

    private static final class Queued {
        private final Object id;
        private final Object content;
        private final Instant availableAt;
        private boolean delivered;

        private Queued(Object id, Object content, Instant availableAt) {
            this.id = id;
            this.content = content;
            this.availableAt = availableAt;
        }
    }

    private final MessageSerializer serializer;
    private final InstantSource clock;
    private final List<Object> sent = new ArrayList<>();
    private final List<Object> acknowledged = new ArrayList<>();
    private final List<Object> rejected = new ArrayList<>();
    // the ids are compared as strings, since a serializer can change the type of a number
    private final Map<String, Queued> queue = new LinkedHashMap<>();
    private int nextId = 1;

    public InMemoryTransport() {
        this(null);
    }

    /** @param serializer encodes the messages, or null to keep the objects as they are */
    public InMemoryTransport(MessageSerializer serializer) {
        this(serializer, InstantSource.system());
    }

    public InMemoryTransport(MessageSerializer serializer, InstantSource clock) {
        this.serializer = serializer;
        this.clock = clock;
    }

    @Override
    public synchronized List<Envelope> get(int fetchSize) {
        List<Envelope> envelopes = new ArrayList<>();
        Instant now = clock.instant();
        for (Queued queued : queue.values()) {
            if (envelopes.size() >= Math.max(1, fetchSize)) {
                break;
            }
            if (!queued.delivered && (queued.availableAt == null || !now.isBefore(queued.availableAt))) {
                queued.delivered = true;
                envelopes.add(decode(queued));
            }
        }

        return envelopes;
    }

    @Override
    public synchronized void ack(Envelope envelope) {
        acknowledged.add(encode(envelope));
        queue.remove(getId(envelope));
    }

    @Override
    public synchronized void reject(Envelope envelope) {
        rejected.add(encode(envelope));
        queue.remove(getId(envelope));
    }

    @Override
    public synchronized void release(Envelope envelope) {
        Queued queued = queue.get(getId(envelope));
        if (queued != null) {
            queued.delivered = false;
        }
    }

    @Override
    public synchronized int getMessageCount() {
        return queue.size();
    }

    /** Returns the queued envelopes in order, delayed ones included. */
    @Override
    public synchronized List<Envelope> all(Integer limit) {
        return queue.values().stream().limit(limit == null ? Long.MAX_VALUE : limit).map(this::decode).toList();
    }

    @Override
    public synchronized Envelope find(Object id) {
        Queued queued = queue.get(String.valueOf(id));

        return queued == null ? null : decode(queued);
    }

    @Override
    public synchronized Envelope send(Envelope envelope) {
        int id = nextId++;
        envelope = envelope.with(new TransportMessageIdStamp(id));
        Object encoded = encode(envelope);
        sent.add(encoded);
        if (serializer == null && !envelope.has(TrustStamp.class) && !envelope.has(ReceivedStamp.class)) {
            // the envelope is handed back as is: a ReceivedStamp must not hide that it was dispatched in this process
            encoded = envelope = envelope.with(TrustStamp.trusted());
        }
        DelayStamp delay = envelope.last(DelayStamp.class);
        queue.put(String.valueOf(id), new Queued(id, encoded, delay == null ? null : clock.instant().plusMillis(delay.delay())));

        return envelope;
    }

    public synchronized void reset() {
        sent.clear();
        queue.clear();
        rejected.clear();
        acknowledged.clear();
    }

    public synchronized List<Envelope> getAcknowledged() {
        return acknowledged.stream().map(this::decode).toList();
    }

    public synchronized List<Envelope> getRejected() {
        return rejected.stream().map(this::decode).toList();
    }

    public synchronized List<Envelope> getSent() {
        return sent.stream().map(this::decode).toList();
    }

    private Object encode(Envelope envelope) {
        return serializer == null ? envelope : serializer.encode(envelope);
    }

    private Envelope decode(Object content) {
        return content instanceof EncodedEnvelope encoded ? serializer.decode(encoded) : (Envelope) content;
    }

    private Envelope decode(Queued queued) {
        Envelope envelope = decode(queued.content);

        // the serializer can return an envelope without stamps, as when the message fails to decode
        return envelope.has(TransportMessageIdStamp.class) ? envelope : envelope.with(new TransportMessageIdStamp(queued.id));
    }

    private static String getId(Envelope envelope) {
        TransportMessageIdStamp stamp = envelope.last(TransportMessageIdStamp.class);
        if (stamp == null) {
            throw new LogicException("No TransportMessageIdStamp found on the Envelope.");
        }

        return String.valueOf(stamp.id());
    }
}
