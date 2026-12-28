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

import static org.junit.jupiter.api.Assertions.*;

import io.github.mateuszbochen.messenger.exception.BatchSendFailedException;
import io.github.mateuszbochen.messenger.exception.TransportException;
import io.github.mateuszbochen.messenger.fixtures.DummyMessage;
import io.github.mateuszbochen.messenger.middleware.SendMessageMiddleware;
import io.github.mateuszbochen.messenger.stamp.BatchStamp;
import io.github.mateuszbochen.messenger.transport.BatchSender;
import io.github.mateuszbochen.messenger.transport.Sender;
import io.github.mateuszbochen.messenger.transport.memory.InMemoryTransport;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

class BatchDispatcherTest {

    private static final class RecordingBatchSender implements BatchSender {
        private final List<Integer> batchSizes = new ArrayList<>();
        private final Integer failingKey;

        private RecordingBatchSender(Integer failingKey) {
            this.failingKey = failingKey;
        }

        @Override
        public Map<Integer, Envelope> sendBatch(Map<Integer, Envelope> envelopes) {
            batchSizes.add(envelopes.size());
            if (failingKey != null) {
                Map<Integer, Envelope> sent = new HashMap<>(envelopes);
                sent.remove(failingKey);
                throw new BatchSendFailedException(sent, Map.of(failingKey, new TransportException("full")));
            }

            return envelopes;
        }

        @Override
        public Envelope send(Envelope envelope) {
            throw new AssertionError("not a batch");
        }
    }

    private static MessageBus bus(Map<String, Sender> senders) {
        return new DefaultMessageBus(new SendMessageMiddleware(envelope -> senders));
    }

    @Test
    void sendsMessagesInOneBatch() {
        RecordingBatchSender sender = new RecordingBatchSender(null);
        InMemoryTransport other = new InMemoryTransport();
        Map<String, Sender> senders = new LinkedHashMap<>();
        senders.put("batch", sender);
        senders.put("other", other);

        List<Envelope> envelopes = new BatchDispatcher(bus(senders)).dispatch(List.of(new DummyMessage("1"), new DummyMessage("2")));

        assertEquals(List.of(2), sender.batchSizes);
        assertEquals(2, other.getMessageCount());
        assertEquals(new DummyMessage("2"), envelopes.get(1).getMessage());
        assertFalse(envelopes.get(0).has(BatchStamp.class));
    }

    @Test
    void tellsWhichMessagesFailed() {
        InMemoryTransport next = new InMemoryTransport();
        Map<String, Sender> senders = new LinkedHashMap<>();
        senders.put("batch", new RecordingBatchSender(1));
        senders.put("next", next);

        BatchSendFailedException e = assertThrows(BatchSendFailedException.class,
            () -> new BatchDispatcher(bus(senders)).dispatch(List.of(new DummyMessage("0"), new DummyMessage("1"), new DummyMessage("2"))));

        assertEquals(Set.of(1), e.getExceptions().keySet());
        assertEquals(Set.of(0, 2), e.getEnvelopes().keySet());
        // a message that failed is not sent to its next transports
        assertEquals(2, next.getMessageCount());
    }

    @Test
    void sendsNothingWhenTheCallbackThrows() {
        InMemoryTransport transport = new InMemoryTransport();

        assertThrows(IllegalStateException.class, () -> new BatchDispatcher(bus(Map.of("t", transport))).run(bus -> {
            bus.dispatch(new DummyMessage("x"));
            throw new IllegalStateException();
        }));

        assertEquals(0, transport.getMessageCount());
    }
}
