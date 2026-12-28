/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.worker;

import static org.junit.jupiter.api.Assertions.*;

import io.github.mateuszbochen.messenger.event.WorkerMessageHandledEvent;
import io.github.mateuszbochen.messenger.execution.ConcurrentExecutionStrategy;
import io.github.mateuszbochen.messenger.fixtures.DummyMessage;
import io.github.mateuszbochen.messenger.fixtures.TestApp;
import io.github.mateuszbochen.messenger.retry.MultiplierRetryStrategy;
import io.github.mateuszbochen.messenger.transport.memory.InMemoryTransport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@Timeout(30)
class ConcurrencyTest {

    @Test
    void handlesMessagesAtTheSameTime() {
        CyclicBarrier barrier = new CyclicBarrier(4);
        TestApp app = new TestApp().route(DummyMessage.class, "async").handle(DummyMessage.class, "h", message -> barrier.await(10, TimeUnit.SECONDS));
        InMemoryTransport async = app.transport("async");
        for (int i = 0; i < 8; i++) {
            app.bus().dispatch(new DummyMessage("" + i));
        }

        app.consume(bus -> new ConcurrentExecutionStrategy(bus, 4), 4, "async");

        assertEquals(8, async.getAcknowledged().size());
    }

    @Test
    void retriesAndSettlesEveryMessageOnce() {
        Map<Object, AtomicInteger> attempts = new ConcurrentHashMap<>();
        TestApp app = new TestApp().route(DummyMessage.class, "async").handle(DummyMessage.class, "h", message -> {
            int attempt = attempts.computeIfAbsent(message, key -> new AtomicInteger()).incrementAndGet();
            if (attempt == 1 && Integer.parseInt(((DummyMessage) message).message()) % 3 == 0) {
                throw new IllegalStateException("once");
            }

            return null;
        });
        InMemoryTransport async = app.transport("async");
        app.retryStrategies.put("async", new MultiplierRetryStrategy(1, 0, 1, 0, 0));
        for (int i = 0; i < 300; i++) {
            app.bus().dispatch(new DummyMessage("" + i));
        }

        app.consume(bus -> new ConcurrentExecutionStrategy(bus, 8), 20, "async");

        assertEquals(0, async.getMessageCount());
        assertEquals(400, async.getAcknowledged().size());
        assertEquals(400, attempts.values().stream().mapToInt(AtomicInteger::get).sum());
    }

    @Test
    void callsTheListenersInTheThreadOfTheWorker() {
        Set<Thread> threads = ConcurrentHashMap.newKeySet();
        Set<Thread> handlerThreads = ConcurrentHashMap.newKeySet();
        TestApp app = new TestApp().route(DummyMessage.class, "async").handle(DummyMessage.class, "h", message -> handlerThreads.add(Thread.currentThread()));
        app.transport("async");
        app.events.addListener(WorkerMessageHandledEvent.class, event -> threads.add(Thread.currentThread()));
        app.bus().dispatch(new DummyMessage("x"));

        app.consume(bus -> new ConcurrentExecutionStrategy(bus, 2), 1, "async");

        assertEquals(Set.of(Thread.currentThread()), threads);
        assertFalse(handlerThreads.contains(Thread.currentThread()));
    }
}
