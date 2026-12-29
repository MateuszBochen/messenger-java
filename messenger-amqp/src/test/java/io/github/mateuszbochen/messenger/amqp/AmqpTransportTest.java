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

import static org.junit.jupiter.api.Assertions.*;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.exception.BatchSendFailedException;
import io.github.mateuszbochen.messenger.exception.LogicException;
import io.github.mateuszbochen.messenger.exception.MessageDecodingFailedException;
import io.github.mateuszbochen.messenger.exception.TransportException;
import io.github.mateuszbochen.messenger.stamp.BusNameStamp;
import io.github.mateuszbochen.messenger.stamp.CorrelationStamp;
import io.github.mateuszbochen.messenger.stamp.DelayStamp;
import io.github.mateuszbochen.messenger.stamp.MessageIdStamp;
import io.github.mateuszbochen.messenger.stamp.RedeliveryStamp;
import io.github.mateuszbochen.messenger.stamp.SentToFailureTransportStamp;
import io.github.mateuszbochen.messenger.stamp.TransportMessageIdStamp;
import io.github.mateuszbochen.messenger.stamp.TransportRedeliveredStamp;
import io.github.mateuszbochen.messenger.transport.serialization.JacksonMessageSerializer;
import io.github.mateuszbochen.messenger.transport.serialization.MessageSerializer;
import io.github.mateuszbochen.messenger.transport.serialization.MessageTypes;
import io.github.mateuszbochen.messenger.transport.serialization.SigningSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Runs against the broker at MESSENGER_TEST_AMQP_DSN, such as {@code amqp://guest:guest@localhost:5672}. */
@EnabledIfEnvironmentVariable(named = "MESSENGER_TEST_AMQP_DSN", matches = ".+")
@Timeout(60)
class AmqpTransportTest {

    public record Order(String id) {
    }

    private static final String DSN = System.getenv("MESSENGER_TEST_AMQP_DSN");

    private final String name = "test_" + UUID.randomUUID().toString().substring(0, 8);
    private final MessageSerializer serializer = new JacksonMessageSerializer(MessageTypes.builder().register(Order.class).build());
    private final List<AmqpTransport> transports = new ArrayList<>();
    private final Set<String> queues = new HashSet<>();

    private AmqpTransport create(Map<String, Object> options) {
        Map<String, Object> all = new LinkedHashMap<>(options);
        all.putIfAbsent("exchange", Map.of("name", name));
        all.putIfAbsent("queues", Map.of(name, Map.of()));
        AmqpTransport transport = new AmqpTransportFactory().createTransport(DSN, all, serializer);
        transports.add(transport);
        queues.addAll(transport.getConnection().getQueueNames());

        return transport;
    }

    @AfterEach
    void cleanUp() throws Exception {
        transports.forEach(AmqpTransport::close);
        broker(channel -> {
            for (String queue : queues) {
                channel.queueDelete(queue);
            }
            channel.exchangeDelete(name);
        });
    }

    private interface Work {
        void run(Channel channel) throws Exception;
    }

    private static void broker(Work work) throws Exception {
        ConnectionFactory factory = new ConnectionFactory();
        factory.setUri(DSN);
        try (Connection connection = factory.newConnection(); Channel channel = connection.createChannel()) {
            work.run(channel);
        }
    }

    private static List<Envelope> receive(AmqpTransport transport, int count) throws InterruptedException {
        List<Envelope> received = new ArrayList<>();
        Instant deadline = Instant.now().plusSeconds(10);
        while (received.size() < count && Instant.now().isBefore(deadline)) {
            int before = received.size();
            for (Envelope envelope : transport.get(count - received.size())) {
                received.add(envelope);
                if (received.size() == count) {
                    break;
                }
            }
            if (received.size() == before) {
                Thread.sleep(20);
            }
        }
        assertEquals(count, received.size());

        return received;
    }

    private static void await(int count, AmqpTransport transport) throws InterruptedException {
        for (int i = 0; i < 100 && transport.getMessageCount() != count; i++) {
            Thread.sleep(50);
        }
        assertEquals(count, transport.getMessageCount());
    }

    private static List<String> ids(List<Envelope> envelopes) {
        return envelopes.stream().map(envelope -> ((Order) envelope.getMessage()).id()).toList();
    }

    @Test
    void sendsAndReceives() throws Exception {
        AmqpTransport transport = create(Map.of());
        assertFalse(transport.get().iterator().hasNext());

        Envelope sent = transport.send(new Envelope(new Order("zażółć"), new BusNameStamp("bus"), new MessageIdStamp("m1"), new CorrelationStamp("c1"), new AmqpPriorityStamp(4)));
        assertEquals("m1", sent.last(TransportMessageIdStamp.class).id());
        assertEquals(1, transport.getMessageCount());

        Envelope received = receive(transport, 1).get(0);
        assertEquals(new Order("zażółć"), received.getMessage());
        assertEquals("bus", received.last(BusNameStamp.class).busName());
        assertEquals("m1", received.last(TransportMessageIdStamp.class).id());
        assertFalse(received.has(TransportRedeliveredStamp.class));
        AmqpReceivedStamp stamp = received.last(AmqpReceivedStamp.class);
        assertEquals(name, stamp.getQueueName());
        assertEquals(name, stamp.getExchange());
        assertEquals("application/json", stamp.getProperties().getContentType());
        assertEquals("c1", stamp.getProperties().getCorrelationId());
        assertEquals(4, stamp.getProperties().getPriority());
        assertEquals(2, stamp.getProperties().getDeliveryMode());

        transport.ack(received);
        transport.close();
        assertEquals(0, transport.getMessageCount(), "an acknowledged message is not delivered again");
        assertThrows(LogicException.class, () -> transport.ack(new Envelope(new Order("x"))));
    }

    @Test
    void deliversAgainWhatWasNotSettled() throws Exception {
        AmqpTransport transport = create(Map.of());
        transport.send(new Envelope(new Order("a")));
        Envelope lost = receive(transport, 1).get(0);
        transport.close();
        assertTrue(assertThrows(TransportException.class, () -> transport.ack(lost)).getMessage().contains("deliver it again"));

        Envelope received = receive(transport, 1).get(0);
        assertTrue(received.has(TransportRedeliveredStamp.class));
        transport.reject(received);
        transport.close();
        assertEquals(0, transport.getMessageCount());
    }

    @Test
    void delaysMessagesAndRetriesOnlyInTheQueueThatFailed() throws Exception {
        String other = name + "_other";
        AmqpTransport transport = create(Map.of("queues", Map.of(name, Map.of(), other, Map.of())));
        Instant start = Instant.now();
        transport.send(new Envelope(new Order("a"), new DelayStamp(345)));
        assertEquals(0, transport.getMessageCount());

        List<Envelope> received = receive(transport, 2);
        assertTrue(Duration.between(start, Instant.now()).toMillis() >= 345);
        assertEquals(Set.of(name, other), Set.copyOf(received.stream().map(envelope -> envelope.last(AmqpReceivedStamp.class).getQueueName()).toList()));
        received.forEach(transport::ack);

        Envelope failed = received.stream().filter(envelope -> envelope.last(AmqpReceivedStamp.class).getQueueName().equals(other)).findFirst().orElseThrow();
        for (int retry = 1; retry <= 2; retry++) {
            transport.send(failed.withoutAll(DelayStamp.class).with(new DelayStamp(50), new RedeliveryStamp(retry)));
            Envelope retried = receive(transport, 1).get(0);
            assertEquals(other, retried.last(AmqpReceivedStamp.class).getQueueName());
            assertEquals(retry, RedeliveryStamp.getRetryCountFromEnvelope(retried));
            transport.ack(retried);
            failed = retried;
        }
        transport.send(failed.withoutAll(DelayStamp.class).with(new RedeliveryStamp(3)));
        assertEquals(other, receive(transport, 1).get(0).last(AmqpReceivedStamp.class).getQueueName(), "without a delay either");
        assertEquals(0, transport.getMessageCount());
    }

    @Test
    void routesMessages() throws Exception {
        AmqpTransport transport = create(Map.of("exchange", Map.of("name", name, "type", "direct", "default_publish_routing_key", "low"),
            "queues", Map.of(name, Map.of("binding_keys", List.of("low")), name + "_high", Map.of("binding_keys", List.of("high", "urgent")))));
        transport.send(new Envelope(new Order("default")));
        transport.send(new Envelope(new Order("urgent"), new AmqpStamp("urgent", Map.of("headers", Map.of("custom", "yes"), "app_id", "shop"))));
        transport.send(new Envelope(new Order("delayed"), new AmqpStamp("high"), new DelayStamp(10)));
        await(3, transport);

        List<Envelope> high = new ArrayList<>();
        transport.getFromQueues(List.of(name + "_high", "unknown"), 10).forEach(high::add);
        assertEquals(List.of("urgent", "delayed"), ids(high));
        AMQP.BasicProperties properties = high.get(0).last(AmqpReceivedStamp.class).getProperties();
        assertEquals("yes", properties.getHeaders().get("custom").toString());
        assertEquals("shop", properties.getAppId());
        assertEquals("high", high.get(1).last(AmqpReceivedStamp.class).getRoutingKey(), "the delay does not change the routing key");

        // a message keeps its properties when it is sent again, but not the headers of its first deliveries
        transport.send(high.get(1).withoutAll(DelayStamp.class).with(new RedeliveryStamp(1)));
        Envelope again = null;
        for (Envelope envelope : transport.getFromQueues(List.of(name + "_high"), 1)) {
            again = envelope;
        }
        assertFalse(again.last(AmqpReceivedStamp.class).getProperties().getHeaders().containsKey("x-death"));
    }

    @Test
    void movesMessagesToAFailureTransport() throws Exception {
        AmqpTransport transport = create(Map.of());
        AmqpTransport failed = create(Map.of("exchange", Map.of("name", name + "_failed", "auto_delete", true), "queues", Map.of(name + "_failed", Map.of())));
        transport.send(new Envelope(new Order("a"), AmqpStamp.withAttributes(Map.of("expiration", "60000", "type", "t"))));
        Envelope received = receive(transport, 1).get(0);
        failed.send(received.with(new SentToFailureTransportStamp("async"), new DelayStamp(0), new RedeliveryStamp(0)));
        transport.ack(received);

        Envelope envelope = receive(failed, 1).get(0);
        assertNull(envelope.last(AmqpReceivedStamp.class).getProperties().getExpiration());
        assertEquals("t", envelope.last(AmqpReceivedStamp.class).getProperties().getType());
        assertEquals("async", envelope.last(SentToFailureTransportStamp.class).originalReceiverName());
    }

    @Test
    void consumesWhatTheBrokerPushes() throws Exception {
        AmqpTransport transport = create(Map.of("prefetch_count", 5, "read_timeout", 0.2));
        for (int i = 0; i < 12; i++) {
            transport.send(new Envelope(new Order("" + i)));
        }
        List<Envelope> received = new ArrayList<>();
        while (received.size() < 11) {
            for (Envelope envelope : receive(transport, 1)) {
                transport.ack(envelope);
                received.add(envelope);
            }
        }
        assertEquals("0", ids(received).get(0));
        assertEquals(11, Set.copyOf(ids(received)).size());

        Envelope last = receive(transport, 1).get(0);
        Instant start = Instant.now();
        assertFalse(transport.get(3).iterator().hasNext());
        assertTrue(Duration.between(start, Instant.now()).toMillis() >= 150, "it waits for messages");
        transport.close();
        last = receive(transport, 1).get(0);
        assertTrue(last.has(TransportRedeliveredStamp.class));
        transport.ack(last);

        broker(channel -> channel.queueDelete(name));
        Thread.sleep(200);
        assertTrue(assertThrows(TransportException.class, () -> transport.get(1)).getMessage().contains("NOT_FOUND"));
    }

    @Test
    void reconnects() throws Exception {
        for (Map<String, Object> options : List.<Map<String, Object>>of(Map.of(), Map.of("prefetch_count", 2, "read_timeout", 0.2))) {
            AmqpTransport transport = create(options);
            transport.send(new Envelope(new Order("a")));
            transport.ack(receive(transport, 1).get(0));
            transport.getConnection().breakConnection();
            transport.send(new Envelope(new Order("b")));
            transport.getConnection().breakConnection();
            assertEquals(List.of("b"), ids(receive(transport, 1)));
            transport.getConnection().breakConnection();
            transport.sendBatch(Map.of(0, new Envelope(new Order("c"))));
            List<Envelope> received = receive(transport, 2);
            assertEquals(Set.of("b", "c"), Set.copyOf(ids(received)));
            received.forEach(transport::ack);
        }
    }

    @Test
    void tellsWhichMessagesTheBrokerRefused() throws Exception {
        AmqpTransport transport = create(Map.of("queues", Map.of(name, Map.of("arguments", Map.of("x-max-length", 2, "x-overflow", "reject-publish")))));
        Map<Integer, Envelope> batch = new LinkedHashMap<>();
        for (int i = 0; i < 5; i++) {
            batch.put(i, new Envelope(new Order("" + i)));
        }
        BatchSendFailedException e = assertThrows(BatchSendFailedException.class, () -> transport.sendBatch(batch));
        assertEquals(Set.of(0, 1), e.getEnvelopes().keySet());
        assertEquals(Set.of(2, 3, 4), e.getExceptions().keySet());
        assertTrue(assertThrows(TransportException.class, () -> transport.send(new Envelope(new Order("x")))).getMessage().contains("nack"));

        assertEquals(List.of("0", "1"), ids(receive(transport, 2)));
        assertTrue(transport.sendBatch(Map.of()).isEmpty());
    }

    @Test
    void reportsTheErrorsOfTheBroker() throws Exception {
        AmqpTransport missing = create(Map.of("auto_setup", false));
        assertTrue(assertThrows(TransportException.class, () -> missing.send(new Envelope(new Order("a")))).getMessage().contains("NOT_FOUND"));
        assertTrue(assertThrows(TransportException.class, () -> missing.get().iterator().hasNext()).getMessage().contains("NOT_FOUND"));
        missing.setup();
        missing.send(new Envelope(new Order("a")));
        assertEquals(List.of("a"), ids(receive(missing, 1)), "it works once the queue exists");

        AmqpTransport conflicting = create(Map.of("exchange", Map.of("name", name, "type", "topic")));
        assertTrue(assertThrows(TransportException.class, conflicting::setup).getMessage().contains("PRECONDITION_FAILED"));

        AmqpTransport refused = new AmqpTransportFactory().createTransport("amqp://nobody:secret@" + DSN.replaceAll(".*@", ""), Map.of(), serializer);
        String message = assertThrows(TransportException.class, () -> refused.send(new Envelope(new Order("a")))).getMessage();
        assertTrue(message.contains("ACCESS_REFUSED"), message);
        assertFalse(message.contains("secret"));
    }

    @Test
    void isSharedBetweenThreads() throws Exception {
        AmqpTransport transport = create(Map.of());
        ExecutorService threads = Executors.newFixedThreadPool(20);
        List<java.util.concurrent.Future<Envelope>> sent = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            String id = "" + i;
            sent.add(threads.submit(() -> transport.send(new Envelope(new Order(id)))));
        }
        for (java.util.concurrent.Future<Envelope> future : sent) {
            future.get();
        }
        threads.shutdown();

        assertEquals(500, Set.copyOf(ids(receive(transport, 500))).size());
    }

    @Test
    void publishesWithoutConfirms() throws Exception {
        AmqpTransport transport = create(Map.of("confirm_timeout", 0, "exchange", Map.of("name", ""), "delay", Map.of("daily_delay_queues", true, "granularity", 100)));
        transport.send(new Envelope(new Order("a"), new AmqpStamp(name)));
        transport.sendBatch(Map.of(0, new Envelope(new Order("b"), new AmqpStamp(name), new DelayStamp(20))));
        assertEquals(List.of("a", "b"), ids(receive(transport, 2)));
        broker(channel -> channel.queueDelete("delay__" + name + "_100_delay_" + LocalDate.now()));
    }

    @Test
    void readsMessagesThatCannotBeDecoded() throws Exception {
        AmqpTransport transport = create(Map.of());
        transport.setup();
        broker(channel -> channel.basicPublish(name, "", null, "nope".getBytes(StandardCharsets.UTF_8)));

        Envelope received = receive(transport, 1).get(0);
        assertInstanceOf(MessageDecodingFailedException.class, received.getMessage());
        transport.reject(received);
    }

    @Test
    void acceptsSignedMessages() throws Exception {
        MessageSerializer signing = new SigningSerializer(serializer, "secret");
        AmqpTransport transport = new AmqpTransportFactory().createTransport(DSN, Map.of("exchange", Map.of("name", name), "queues", Map.of(name, Map.of())), signing);
        transports.add(transport);
        queues.add(name);
        transport.send(new Envelope(new Order("a")));

        assertEquals(List.of("a"), ids(receive(transport, 1)));
    }
}
