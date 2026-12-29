/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.amqp;

import com.rabbitmq.client.LongString;
import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.exception.LogicException;
import io.github.mateuszbochen.messenger.exception.MessageDecodingFailedException;
import io.github.mateuszbochen.messenger.stamp.TransportMessageIdStamp;
import io.github.mateuszbochen.messenger.stamp.TransportRedeliveredStamp;
import io.github.mateuszbochen.messenger.transport.serialization.EncodedEnvelope;
import io.github.mateuszbochen.messenger.transport.serialization.MessageSerializer;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/** Reads messages from the queues, one by one or as the broker pushes them. */
final class AmqpReceiver {

    private final AmqpConnection connection;
    private final MessageSerializer serializer;

    AmqpReceiver(AmqpConnection connection, MessageSerializer serializer) {
        this.connection = connection;
        this.serializer = serializer;
    }

    Iterable<Envelope> getFromQueues(List<String> names, int fetchSize) {
        List<String> queueNames = connection.getQueueNames().stream().filter(names::contains).toList();
        int limit = Math.max(1, fetchSize);
        if (connection.isConsuming()) {
            return connection.consume(queueNames, limit).stream().map(this::decode).toList();
        }

        return () -> new Fetcher(queueNames, limit);
    }

    void ack(Envelope envelope) {
        connection.ack(findStamp(envelope));
    }

    void reject(Envelope envelope) {
        connection.reject(findStamp(envelope));
    }

    private Envelope decode(AmqpConnection.Received received) {
        AmqpReceivedStamp stamp = received.stamp();
        Map<String, String> headers = new LinkedHashMap<>();
        if (stamp.getProperties().getHeaders() != null) {
            stamp.getProperties().getHeaders().forEach((name, value) -> {
                // the broker adds structured headers, such as "x-death", that no serializer writes
                if (value instanceof LongString || value instanceof String || value instanceof Number || value instanceof Boolean) {
                    headers.put(name, value.toString());
                }
            });
        }
        EncodedEnvelope encoded = new EncodedEnvelope(new String(received.body(), StandardCharsets.UTF_8), headers, Map.of("routing_key", stamp.getRoutingKey()));

        Envelope envelope;
        try {
            envelope = serializer.decode(encoded).withoutAll(TransportMessageIdStamp.class);
        } catch (MessageDecodingFailedException e) {
            envelope = MessageDecodingFailedException.wrap(encoded, e.getMessage(), e);
        }
        envelope = envelope.with(stamp);
        String id = stamp.getProperties().getMessageId();
        if (id != null && !id.isEmpty()) {
            envelope = envelope.with(new TransportMessageIdStamp(id));
        }

        return stamp.isRedelivered() ? envelope.with(new TransportRedeliveredStamp()) : envelope;
    }

    private static AmqpReceivedStamp findStamp(Envelope envelope) {
        AmqpReceivedStamp stamp = envelope.last(AmqpReceivedStamp.class);
        if (stamp == null) {
            throw new LogicException("No AmqpReceivedStamp found on the Envelope.");
        }

        return stamp;
    }

    /** Asks the queues in turn, and only once the worker is ready for the next message. Each queue is asked at least once. */
    private final class Fetcher implements Iterator<Envelope> {
        private final Deque<String> round;
        private final List<String> nextRound = new ArrayList<>();
        private int remaining;
        private boolean firstRound = true;
        private Envelope next;

        private Fetcher(List<String> queueNames, int fetchSize) {
            this.round = new ArrayDeque<>(queueNames);
            this.remaining = fetchSize;
        }

        @Override
        public boolean hasNext() {
            while (next == null) {
                if (round.isEmpty()) {
                    firstRound = false;
                    round.addAll(nextRound);
                    nextRound.clear();
                }
                if (round.isEmpty() || (remaining <= 0 && !firstRound)) {
                    return false;
                }
                String queueName = round.removeFirst();
                AmqpConnection.Received received = connection.get(queueName);
                // an empty queue is not asked again
                if (received != null) {
                    nextRound.add(queueName);
                    remaining--;
                    next = decode(received);
                }
            }

            return true;
        }

        @Override
        public Envelope next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            Envelope envelope = next;
            next = null;

            return envelope;
        }
    }
}
