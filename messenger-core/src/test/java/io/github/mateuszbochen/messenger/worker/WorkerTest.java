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

import io.github.mateuszbochen.messenger.DefaultMessageBus;
import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.cooldown.MultiplierCooldownStrategy;
import io.github.mateuszbochen.messenger.event.SimpleEventDispatcher;
import io.github.mateuszbochen.messenger.event.WorkerMessageFailedEvent;
import io.github.mateuszbochen.messenger.event.WorkerRunningEvent;
import io.github.mateuszbochen.messenger.event.WorkerStoppedEvent;
import io.github.mateuszbochen.messenger.event.WorkerTransportCoolingDownEvent;
import io.github.mateuszbochen.messenger.exception.MessageDecodingFailedException;
import io.github.mateuszbochen.messenger.exception.StopWorkerException;
import io.github.mateuszbochen.messenger.exception.TransportException;
import io.github.mateuszbochen.messenger.exception.UnrecoverableMessageHandlingException;
import io.github.mateuszbochen.messenger.fixtures.DummyMessage;
import io.github.mateuszbochen.messenger.fixtures.MutableClock;
import io.github.mateuszbochen.messenger.fixtures.RecordingHandler;
import io.github.mateuszbochen.messenger.fixtures.TestApp;
import io.github.mateuszbochen.messenger.listener.StopWorkerOnMessageLimitListener;
import io.github.mateuszbochen.messenger.listener.StopWorkerOnRestartSignalListener;
import io.github.mateuszbochen.messenger.retry.MultiplierRetryStrategy;
import io.github.mateuszbochen.messenger.retry.RetryStrategy;
import io.github.mateuszbochen.messenger.stamp.ErrorDetailsStamp;
import io.github.mateuszbochen.messenger.stamp.NonSendableStamp;
import io.github.mateuszbochen.messenger.stamp.RedeliveryStamp;
import io.github.mateuszbochen.messenger.stamp.SentStamp;
import io.github.mateuszbochen.messenger.stamp.SentToFailureTransportStamp;
import io.github.mateuszbochen.messenger.stamp.TransportRedeliveredStamp;
import io.github.mateuszbochen.messenger.transport.KeepaliveReceiver;
import io.github.mateuszbochen.messenger.transport.Receiver;
import io.github.mateuszbochen.messenger.transport.memory.InMemoryTransport;
import io.github.mateuszbochen.messenger.transport.serialization.EncodedEnvelope;
import io.github.mateuszbochen.messenger.transport.serialization.MessageSerializer;
import io.github.mateuszbochen.messenger.util.InMemoryKeyValueStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

@Timeout(30)
class WorkerTest {

    private static final RetryStrategy TWO_RETRIES = new MultiplierRetryStrategy(2, 1000, 2, 0, 0);

    @Test
    void consumesMessages() {
        TestApp app = new TestApp().route(DummyMessage.class, "async");
        InMemoryTransport async = app.transport("async");
        RecordingHandler handler = new RecordingHandler();
        app.handle(DummyMessage.class, "h", handler);

        Envelope sent = app.bus().dispatch(new DummyMessage("x"));
        assertTrue(sent.has(SentStamp.class));
        assertTrue(handler.handled.isEmpty());
        app.consume("async");

        assertEquals(List.of(new DummyMessage("x")), handler.handled);
        assertEquals(1, async.getAcknowledged().size());
        assertEquals(0, async.getMessageCount());
    }

    @Test
    void retriesThenSendsToTheFailureTransport() {
        TestApp app = new TestApp().route(DummyMessage.class, "async");
        InMemoryTransport async = app.transport("async");
        InMemoryTransport failed = app.transport("failed");
        app.retryStrategies.put("async", TWO_RETRIES);
        app.failureTransports.put("async", "failed");
        RecordingHandler failing = new RecordingHandler(4, () -> new IllegalStateException("no"));
        RecordingHandler succeeding = new RecordingHandler();
        app.handle(DummyMessage.class, "failing", failing).handle(DummyMessage.class, "succeeding", succeeding);

        app.bus().dispatch(new DummyMessage("x"));
        app.consume("async");
        assertEquals(1, failing.handled.size());
        app.clock.advance(Duration.ofMillis(999));
        app.consume("async");
        assertEquals(1, failing.handled.size());
        app.clock.advance(Duration.ofMillis(1));
        app.consume("async");
        assertEquals(2, failing.handled.size());
        app.clock.advance(Duration.ofSeconds(2));
        app.consume("async");

        assertEquals(3, failing.handled.size());
        assertEquals(1, succeeding.handled.size(), "a handler that succeeded is not run again");
        assertEquals(0, async.getMessageCount());
        Envelope envelope = failed.all(null).get(0);
        assertEquals("async", envelope.last(SentToFailureTransportStamp.class).originalReceiverName());
        assertEquals("java.lang.IllegalStateException", envelope.last(ErrorDetailsStamp.class).exceptionClass());
        assertEquals(1, envelope.all(ErrorDetailsStamp.class).size(), "the same error is described once");

        // the failure transport handles it as the original transport did
        app.consume("failed");
        assertEquals(4, failing.handled.size());
        assertEquals(1, succeeding.handled.size());
    }

    @Test
    void doesNotRetryUnrecoverableFailures() {
        TestApp app = new TestApp().route(DummyMessage.class, "async");
        InMemoryTransport async = app.transport("async");
        app.retryStrategies.put("async", TWO_RETRIES);
        app.handle(DummyMessage.class, "h", new RecordingHandler(1, () -> new UnrecoverableMessageHandlingException("no")));

        app.bus().dispatch(new DummyMessage("x"));
        app.consume("async");

        assertEquals(1, async.getRejected().size());
        assertEquals(0, async.getMessageCount());
    }

    @Test
    void survivesErrorsOfHandlers() {
        TestApp app = new TestApp().route(DummyMessage.class, "async");
        InMemoryTransport async = app.transport("async");
        app.handle(DummyMessage.class, "h", message -> recurse(1));

        app.bus().dispatch(new DummyMessage("x"));
        app.consume("async");

        assertEquals(1, async.getRejected().size());
    }

    private static int recurse(int n) {
        return recurse(n + 1) + recurse(n + 2);
    }

    @Test
    void retriesDecodingFailuresAndRecovers() {
        TestApp app = new TestApp().route(DummyMessage.class, "async");
        AtomicBoolean broken = new AtomicBoolean(true);
        MessageSerializer inner = TestApp.serializer();
        app.transport("async", new MessageSerializer() {
            @Override
            public Envelope decode(EncodedEnvelope encoded) {
                return broken.get() ? MessageDecodingFailedException.wrap(encoded, "broken", null).with(inner.decode(encoded).withoutStampsOfType(NonSendableStamp.class).allStamps()) : inner.decode(encoded);
            }

            @Override
            public EncodedEnvelope encode(Envelope envelope) {
                return inner.encode(envelope);
            }
        });
        app.retryStrategies.put("async", TWO_RETRIES);
        RecordingHandler handler = new RecordingHandler();
        app.handle(DummyMessage.class, "h", handler);

        app.bus().dispatch(new DummyMessage("x"));
        app.consume("async");
        assertTrue(handler.handled.isEmpty());
        broken.set(false);
        app.clock.advance(Duration.ofSeconds(1));
        app.consume("async");

        assertEquals(List.of(new DummyMessage("x")), handler.handled);
    }

    @Test
    void limitsTheRetryHistory() {
        TestApp app = new TestApp().route(DummyMessage.class, "async");
        InMemoryTransport async = app.transport("async");
        app.retryStrategies.put("async", new MultiplierRetryStrategy(50, 0, 1, 0, 0));
        app.handle(DummyMessage.class, "h", new RecordingHandler(30, () -> new IllegalStateException("no")));

        app.bus().dispatch(new DummyMessage("x"));
        app.consume("async");

        List<RedeliveryStamp> history = async.getAcknowledged().get(30).all(RedeliveryStamp.class);
        assertEquals(10, history.size());
        assertEquals(1, history.get(0).retryCount());
        assertEquals(30, history.get(9).retryCount());
    }

    @Test
    void rejectsRedeliveredMessagesFirst() {
        List<String> calls = new ArrayList<>();
        TestApp app = new TestApp();
        app.transport("async");
        app.retryStrategies.put("async", TWO_RETRIES);
        app.bus();
        app.events.addListener(WorkerMessageFailedEvent.class, 1000, event -> calls.add("failed"));
        StubReceiver receiver = new StubReceiver(List.of(new Envelope(new DummyMessage("x"), new TransportRedeliveredStamp())), calls);

        Worker.builder(app.bus()).receiver("async", receiver).eventDispatcher(app.events).build().run(WorkerOptions.DEFAULTS.withStopWhenEmpty(true));

        assertEquals(List.of("reject", "failed"), calls);
        assertEquals(1, ((InMemoryTransport) app.transports.get("async")).getMessageCount());
    }

    @Test
    void respectsThePriorityOfReceivers() {
        TestApp app = new TestApp();
        InMemoryTransport low = app.transport("low");
        InMemoryTransport high = app.transport("high");
        RecordingHandler handler = new RecordingHandler();
        app.handle(DummyMessage.class, "h", message -> {
            if (((DummyMessage) message).message().equals("low1")) {
                high.send(new Envelope(new DummyMessage("high2")));
            }

            return handler.handle(message);
        });
        low.send(new Envelope(new DummyMessage("low1")));
        low.send(new Envelope(new DummyMessage("low2")));
        high.send(new Envelope(new DummyMessage("high1")));

        app.consume("high", "low");

        assertEquals("[high1, low1, high2, low2]", handler.handled.stream().map(message -> ((DummyMessage) message).message()).toList().toString());
    }

    @Test
    void releasesTheMessagesItDidNotHandle() {
        TestApp app = new TestApp().route(DummyMessage.class, "async").handle(DummyMessage.class, "h", message -> null);
        InMemoryTransport async = app.transport("async");
        for (int i = 0; i < 5; i++) {
            app.bus().dispatch(new DummyMessage("" + i));
        }
        SimpleEventDispatcher events = SimpleEventDispatcher.scopedFrom(app.events);
        events.addSubscriber(new StopWorkerOnMessageLimitListener(2));

        Worker.builder(app.bus()).receiver("async", async).eventDispatcher(events).build().run(WorkerOptions.DEFAULTS.withFetchSize(4));

        assertEquals(3, async.getMessageCount());
        assertEquals(3, async.get(10).size());
    }

    @Test
    void stopsFromAnotherThreadWhileSleeping() throws Exception {
        TestApp app = new TestApp();
        app.transport("async");
        CountDownLatch idle = new CountDownLatch(1);
        SimpleEventDispatcher events = new SimpleEventDispatcher();
        List<Object> stopped = new CopyOnWriteArrayList<>();
        events.addListener(WorkerRunningEvent.class, event -> idle.countDown());
        events.addListener(WorkerStoppedEvent.class, stopped::add);
        Worker worker = Worker.builder(app.bus()).receiver("async", app.transports.get("async")).eventDispatcher(events).build();
        Thread thread = new Thread(() -> worker.run(WorkerOptions.DEFAULTS.withSleep(Duration.ofMinutes(5))));
        thread.start();
        idle.await();

        worker.stop();
        thread.join(5000);

        assertFalse(thread.isAlive());
        assertEquals(1, stopped.size());
    }

    @Test
    void stopsWhenInterrupted() throws Exception {
        TestApp app = new TestApp();
        app.transport("async");
        CountDownLatch idle = new CountDownLatch(1);
        AtomicBoolean interrupted = new AtomicBoolean();
        SimpleEventDispatcher events = new SimpleEventDispatcher();
        events.addListener(WorkerRunningEvent.class, event -> idle.countDown());
        Worker worker = Worker.builder(app.bus()).receiver("async", app.transports.get("async")).eventDispatcher(events).build();
        Thread thread = new Thread(() -> {
            worker.run(WorkerOptions.DEFAULTS.withSleep(Duration.ofMinutes(5)));
            interrupted.set(Thread.currentThread().isInterrupted());
        });
        thread.start();
        idle.await();

        thread.interrupt();
        thread.join(5000);

        assertFalse(thread.isAlive());
        assertTrue(interrupted.get());
    }

    @Test
    void stopsOnTheRestartSignal() {
        MutableClock clock = new MutableClock();
        InMemoryKeyValueStore store = new InMemoryKeyValueStore();
        store.put(StopWorkerOnRestartSignalListener.key(null), clock.instant().minusSeconds(1).toString());
        SimpleEventDispatcher events = new SimpleEventDispatcher();
        events.addSubscriber(new StopWorkerOnRestartSignalListener(store, clock));
        AtomicInteger runs = new AtomicInteger();
        events.addListener(WorkerRunningEvent.class, 10, event -> {
            if (runs.incrementAndGet() == 3) {
                store.put(StopWorkerOnRestartSignalListener.key("async"), clock.instant().plusSeconds(1).toString());
            }
        });

        Worker.builder(new DefaultMessageBus()).receiver("async", new InMemoryTransport()).eventDispatcher(events).build().run(WorkerOptions.DEFAULTS.withSleep(Duration.ofMillis(1)));

        assertEquals(3, runs.get());
    }

    @Test
    void stopsOnTheSignalOfAHandler() {
        TestApp app = new TestApp().route(DummyMessage.class, "async").handle(DummyMessage.class, "h", message -> {
            throw new StopWorkerException();
        });
        InMemoryTransport async = app.transport("async");
        app.bus().dispatch(new DummyMessage("1"));
        app.bus().dispatch(new DummyMessage("2"));

        Worker.builder(app.bus()).receiver("async", async).eventDispatcher(app.events).build().run();

        assertEquals(1, async.getMessageCount());
    }

    @Test
    void keepsConsumingOtherTransportsDuringACooldown() {
        MutableClock clock = new MutableClock();
        TestApp app = new TestApp().handle(DummyMessage.class, "h", new RecordingHandler(2, () -> new IllegalStateException("down")));
        InMemoryTransport failing = app.transport("failing");
        for (int i = 0; i < 3; i++) {
            failing.send(new Envelope(new DummyMessage("" + i)));
        }
        List<String> events = new ArrayList<>();
        app.events.addListener(WorkerTransportCoolingDownEvent.class, event -> events.add(event.transportName()));

        Worker.builder(app.bus()).receiver("failing", failing).eventDispatcher(app.events).clock(clock)
            .cooldownStrategy("failing", new MultiplierCooldownStrategy(2, 60000, 1, 0, 0, clock)).build().run(WorkerOptions.DEFAULTS.withStopWhenEmpty(true));

        assertEquals(1, failing.getMessageCount());
        assertEquals(List.of("failing"), events);
    }

    @Test
    void failsToFetchWithoutCooldownStrategy() {
        Receiver broken = new StubReceiver(null, new ArrayList<>());

        assertThrows(TransportException.class, () -> Worker.builder(new DefaultMessageBus()).receiver("broken", broken).build().run());

        MultiplierCooldownStrategy cooldown = new MultiplierCooldownStrategy(1, 60000, 1, 0, 0, InstantSource.system());
        Worker.builder(new DefaultMessageBus()).receiver("broken", broken).cooldownStrategy("broken", cooldown).build().run(WorkerOptions.DEFAULTS.withStopWhenEmpty(true));
        assertTrue(cooldown.checkStatus("broken").isCoolingDown());
    }

    @Test
    void keepsMessagesAlive() {
        CountDownLatch pings = new CountDownLatch(2);
        class KeepaliveStub extends StubReceiver implements KeepaliveReceiver {
            private KeepaliveStub() {
                super(List.of(new Envelope(new DummyMessage("x"))), new ArrayList<>());
            }

            @Override
            public void keepalive(Envelope envelope, Duration duration) {
                pings.countDown();
                throw new TransportException("a failure must not stop the next requests");
            }
        }
        TestApp app = new TestApp().handle(DummyMessage.class, "h", message -> pings.await(10, TimeUnit.SECONDS));

        Worker.builder(app.bus()).receiver("a", new KeepaliveStub()).build().run(WorkerOptions.DEFAULTS.withStopWhenEmpty(true).withKeepalive(Duration.ofMillis(10)));

        assertEquals(0, pings.getCount());
    }

    /** Returns its messages once, then none. */
    static class StubReceiver implements Receiver {
        private final Iterator<Envelope> envelopes;
        private final List<String> calls;

        StubReceiver(List<Envelope> envelopes, List<String> calls) {
            this.envelopes = envelopes == null ? null : envelopes.iterator();
            this.calls = calls;
        }

        @Override
        public Iterable<Envelope> get(int fetchSize) {
            if (envelopes == null) {
                throw new TransportException("no connection");
            }

            return envelopes.hasNext() ? List.of(envelopes.next()) : List.of();
        }

        @Override
        public void ack(Envelope envelope) {
            calls.add("ack");
        }

        @Override
        public void reject(Envelope envelope) {
            calls.add("reject");
        }
    }
}
