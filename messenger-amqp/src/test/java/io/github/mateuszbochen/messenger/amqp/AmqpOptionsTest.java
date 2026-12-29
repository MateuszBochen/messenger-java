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

import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import io.github.mateuszbochen.messenger.exception.LogicException;
import io.github.mateuszbochen.messenger.transport.serialization.StampCodec;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

class AmqpOptionsTest {

    private static AmqpOptions parse(String dsn) {
        return AmqpOptions.parse(dsn, Map.of());
    }

    @Test
    void hasTheSameDefaultsAsSymfony() {
        AmqpOptions options = parse("amqp://localhost");

        assertEquals("localhost", options.host());
        assertEquals(5672, options.port());
        assertEquals("/", options.vhost());
        assertEquals("messages", options.exchange().name());
        assertEquals("fanout", options.exchange().type());
        assertEquals(Set.of("messages"), options.queues().keySet());
        assertEquals(List.of(""), options.queues().get("messages").binding().keys());
        assertTrue(options.queues().get("messages").durable());
        assertEquals("delays", options.delay().exchangeName());
        assertEquals("delay_%exchange_name%_%routing_key%_%delay%", options.delay().queueNamePattern());
        assertEquals(Duration.ofSeconds(10), options.confirmTimeout());
        assertNull(options.tls());
        assertTrue(options.autoSetup());
        assertEquals("localhost", parse("amqp://").host());
        assertEquals(5671, parse("amqps://host").port());
        assertTrue(parse("amqps://host").tls().verify());
    }

    @Test
    void readsTheDsn() {
        AmqpOptions options = parse("amqp://us%40er:p%2Fa+ss@rabbit_mq:1234/%2f/orders");

        assertEquals("us@er", options.login());
        assertEquals("p/a+ss", options.password());
        assertEquals("rabbit_mq", options.host());
        assertEquals(1234, options.port());
        assertEquals("/", options.vhost());
        assertEquals("orders", options.exchange().name());
        assertEquals(Set.of("orders"), options.queues().keySet());
        assertEquals("shop", parse("amqp://host/shop").vhost());
        assertEquals("::1", parse("amqp://[::1]:5672").host());
        assertFalse(options.toString().contains("a+ss"));
    }

    @Test
    void readsTheQuery() {
        AmqpOptions options = AmqpOptions.parse("amqp://host/%2f/x?exchange[name]=e&exchange[type]=direct&queues[a][binding_keys][]=k1&queues[a][binding_keys][]=k2"
            + "&queues[a][arguments][x-max-priority]=5&queues[b]&delay[granularity]=1&auto_setup=false&confirm_timeout=0.5", Map.of("exchange", Map.of("type", "topic", "durable", false), "heartbeat", 5));

        assertEquals("e", options.exchange().name());
        assertEquals("direct", options.exchange().type(), "the query wins");
        assertFalse(options.exchange().durable(), "the other options are kept");
        assertEquals(List.of("k1", "k2"), options.queues().get("a").binding().keys());
        assertEquals(5L, options.queues().get("a").arguments().get("x-max-priority"));
        assertTrue(options.queues().containsKey("b"));
        assertEquals(1, options.delay().granularity());
        assertFalse(options.autoSetup());
        assertEquals(Duration.ofMillis(500), options.confirmTimeout());
        assertEquals(5, options.heartbeat());
        assertNull(parse("amqp://host?confirm_timeout=0").confirmTimeout());
        assertTrue(parse("amqp://host?queues=false").queues().isEmpty());
        assertEquals("", parse("amqp://host?exchange[name]=").exchange().name());
    }

    @Test
    void readsTheOptionsHoweverTheyAreWritten() {
        Map<String, Object> queue = new LinkedHashMap<>();
        queue.put("binding-keys", Map.of("0", "k"));
        queue.put("arguments", Map.of("x-message-ttl", "100", "x-queue-type", "quorum"));
        queue.put("bindings", Map.of("other", Map.of("binding_keys", "single")));
        Map<String, Object> queues = new LinkedHashMap<>();
        queues.put("first", queue);
        queues.put("second", "");
        queues.put("third", null);

        AmqpOptions options = AmqpOptions.parse("amqp://host", Map.of("queues", queues, "prefetch-count", "10", "user", "u", "password", "p"));

        assertEquals(List.of("first", "second", "third"), List.copyOf(options.queues().keySet()));
        assertEquals(List.of("k"), options.queues().get("first").binding().keys());
        assertEquals(Map.of("x-message-ttl", 100L, "x-queue-type", "quorum"), options.queues().get("first").arguments());
        assertEquals(List.of("single"), options.queues().get("first").bindings().get("other").keys());
        assertEquals(10, options.prefetchCount());
        assertEquals("u", options.login());
        assertEquals(Set.of("a", "b"), AmqpOptions.parse("amqp://host", Map.of("queues", List.of("a", "b"))).queues().keySet());
    }

    @Test
    void refusesInvalidOptions() {
        assertTrue(assertThrows(LogicException.class, () -> parse("amqp://host?nope=1")).getMessage().contains("\"nope\""));
        assertTrue(assertThrows(LogicException.class, () -> parse("amqp://host?exchange[nope]=1")).getMessage().contains("\"exchange.nope\""));
        assertTrue(assertThrows(LogicException.class, () -> parse("amqp://host?queues[q][nope]=1")).getMessage().contains("\"queues.q.nope\""));
        assertTrue(assertThrows(InvalidArgumentException.class, () -> parse("amqp://host?queues[q]=1")).getMessage().contains("\"queues.q\""));
        assertTrue(assertThrows(InvalidArgumentException.class, () -> parse("amqp://host?delay[granularity]=0")).getMessage().contains("\"delay.granularity\""));
        assertTrue(assertThrows(InvalidArgumentException.class, () -> parse("amqp://host?confirm_timeout=-1")).getMessage().contains("\"confirm_timeout\""));
        assertTrue(assertThrows(InvalidArgumentException.class, () -> parse("amqp://host?auto_setup=maybe")).getMessage().contains("\"auto_setup\""));
        assertTrue(assertThrows(InvalidArgumentException.class, () -> parse("amqp://host?queues[q][arguments][x-expires]=soon")).getMessage().contains("x-expires"));
        assertTrue(assertThrows(InvalidArgumentException.class, () -> parse("amqp://host?exchange[bindings][source]=")).getMessage().contains("\"source\""));
        assertThrows(InvalidArgumentException.class, () -> parse("amqps://host?cert=/a"));

        for (String dsn : List.of("amqp://user:sec/ret@host:port", "amqp://user:secret%zz@host")) {
            assertFalse(assertThrows(InvalidArgumentException.class, () -> parse(dsn)).getMessage().contains("sec"));
        }
    }

    @Test
    void refusesUnknownAttributes() {
        assertThrows(InvalidArgumentException.class, () -> AmqpStamp.withAttributes(Map.of("contentType", "x")));
    }

    @Test
    void keepsItsStampInAnOutbox() {
        StampCodec codec = new StampCodec();
        AmqpStamp stamp = new AmqpStamp("key", Map.of("priority", 3, "headers", Map.of("a", "b")));

        assertEquals(List.of(stamp), codec.decode(AmqpStamp.class, codec.encode(List.of(stamp))));
    }
}
