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

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.event.HandlerSuccessEvent;
import io.github.mateuszbochen.messenger.event.SimpleEventDispatcher;
import io.github.mateuszbochen.messenger.event.WorkerMessageHandledEvent;
import io.github.mateuszbochen.messenger.event.WorkerRunningEvent;
import io.github.mateuszbochen.messenger.exception.HandlerFailedException;
import io.github.mateuszbochen.messenger.execution.ConcurrentExecutionStrategy;
import io.github.mateuszbochen.messenger.fixtures.DummyMessage;
import io.github.mateuszbochen.messenger.fixtures.TestApp;
import io.github.mateuszbochen.messenger.handler.AbstractBatchHandler;
import io.github.mateuszbochen.messenger.handler.MessageHandler;
import io.github.mateuszbochen.messenger.retry.MultiplierRetryStrategy;
import io.github.mateuszbochen.messenger.stamp.HandledStamp;
import io.github.mateuszbochen.messenger.transport.memory.InMemoryTransport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

@Timeout(30)
class BatchHandlingTest {

    private static class SumHandler extends AbstractBatchHandler<DummyMessage, Integer> {
        final List<Integer> sizes = Collections.synchronizedList(new ArrayList<>());
        final Set<String> nacked;
        volatile boolean broken;

        SumHandler(String... nacked) {
            this.nacked = Set.of(nacked);
        }

        @Override
        protected int getBatchSize() {
            return 3;
        }

        @Override
        protected Duration getIdleTimeout() {
            return null;
        }

        @Override
        protected void process(List<Job<DummyMessage, Integer>> jobs) {
            sizes.add(jobs.size());
            if (broken) {
                throw new IllegalStateException("batch");
            }
            for (Job<DummyMessage, Integer> job : jobs) {
                if (nacked.contains(job.message().message())) {
                    job.acknowledger().nack(new IllegalArgumentException(job.message().message()));
                } else {
                    job.acknowledger().ack(jobs.size());
                }
            }
        }
    }

    private static TestApp app(MessageHandler<?, ?> handler, int messages) {
        TestApp app = new TestApp().route(DummyMessage.class, "async").handle(DummyMessage.class, "batch", handler);
        app.transport("async");
        for (int i = 0; i < messages; i++) {
            app.bus().dispatch(new DummyMessage("" + i));
        }

        return app;
    }

    private static InMemoryTransport async(TestApp app) {
        return (InMemoryTransport) app.transports.get("async");
    }

    @Test
    void handlesAMessageAloneOutsideOfAWorker() {
        SumHandler handler = new SumHandler("bad");
        TestApp app = new TestApp().handle(DummyMessage.class, "batch", handler);

        assertEquals(1, app.bus().dispatch(new DummyMessage("x")).last(HandledStamp.class).result());
        HandlerFailedException e = assertThrows(HandlerFailedException.class, () -> app.bus().dispatch(new DummyMessage("bad")));
        assertInstanceOf(IllegalArgumentException.class, e.getCause());
    }

    @Test
    void acknowledgesFullAndPartialBatches() {
        SumHandler handler = new SumHandler();
        TestApp app = app(handler, 7);
        List<String> events = new ArrayList<>();
        app.events.addListener(HandlerSuccessEvent.class, event -> events.add("success"));

        app.consume("async");

        assertEquals(List.of(3, 3, 1), handler.sizes);
        assertEquals(7, async(app).getAcknowledged().size());
        assertEquals(0, async(app).getMessageCount());
        assertEquals(7, events.size());
        async(app).getAcknowledged().forEach(envelope -> assertEquals("batch", envelope.last(HandledStamp.class).handlerName()));
    }

    @Test
    void rejectsOnlyTheNackedMessages() {
        TestApp app = app(new SumHandler("1", "4"), 5);

        app.consume("async");

        assertEquals(Set.of(new DummyMessage("1"), new DummyMessage("4")), async(app).getRejected().stream().map(Envelope::getMessage).collect(Collectors.toSet()));
        assertEquals(3, async(app).getAcknowledged().size());
    }

    @Test
    void failsTheWholeBatchWhenProcessThrows() {
        SumHandler handler = new SumHandler();
        handler.broken = true;
        TestApp app = app(handler, 4);
        app.retryStrategies.put("async", new MultiplierRetryStrategy(1, 1000, 1, 0, 0));

        app.consume("async");
        assertEquals(4, async(app).getMessageCount(), "all messages wait for their retry");
        handler.broken = false;
        app.clock.advance(Duration.ofSeconds(1));
        app.consume("async");

        assertEquals(List.of(3, 1, 3, 1), handler.sizes);
        assertEquals(0, async(app).getMessageCount());
        assertEquals(0, async(app).getRejected().size());
    }

    @Test
    void waitsForAllBatchHandlersAndSkipsTheOnesThatSucceeded() {
        SumHandler first = new SumHandler();
        SumHandler second = new SumHandler("1");
        TestApp app = new TestApp().route(DummyMessage.class, "async").handle(DummyMessage.class, "first", first).handle(DummyMessage.class, "second", second);
        app.transport("async");
        app.retryStrategies.put("async", new MultiplierRetryStrategy(1, 1000, 1, 0, 0));
        for (int i = 0; i < 3; i++) {
            app.bus().dispatch(new DummyMessage("" + i));
        }

        app.consume("async");
        app.clock.advance(Duration.ofSeconds(1));
        app.consume("async");

        assertEquals(List.of(3), first.sizes);
        assertEquals(List.of(3, 1), second.sizes);
        assertEquals(0, async(app).getMessageCount());
        assertEquals(1, async(app).getRejected().size());
    }

    @Test
    void runsAgainTheBatchesFlushedByAFailedDispatch() {
        SumHandler first = new SumHandler();
        SumHandler second = new SumHandler();
        second.broken = true;
        TestApp app = new TestApp().route(DummyMessage.class, "async").handle(DummyMessage.class, "first", first).handle(DummyMessage.class, "second", second);
        app.transport("async");
        app.retryStrategies.put("async", new MultiplierRetryStrategy(1, 1000, 1, 0, 0));
        for (int i = 0; i < 3; i++) {
            app.bus().dispatch(new DummyMessage("" + i));
        }

        app.consume("async");
        second.broken = false;
        app.clock.advance(Duration.ofSeconds(1));
        app.consume("async");

        // a middleware can have undone the work of the first batch, as a transaction does
        assertEquals(List.of(3, 3), first.sizes);
        assertEquals(List.of(3, 3), second.sizes);
        assertEquals(0, async(app).getRejected().size());
    }

    @Test
    void doesNotMixTheFailureOfAnotherHandlerWithTheBatch() {
        SumHandler batch = new SumHandler();
        TestApp app = app(batch, 0);
        app.handle(DummyMessage.class, "other", message -> {
            throw new IllegalStateException("other");
        });

        for (int i = 0; i < 2; i++) {
            async(app).send(new Envelope(new DummyMessage("" + i)));
        }
        app.consume("async");

        // each failed message flushes its batch, whose work is kept
        assertEquals(List.of(1, 1), batch.sizes);
        assertEquals(2, async(app).getRejected().size());
        assertEquals(List.of("batch"), async(app).getRejected().get(0).all(HandledStamp.class).stream().map(HandledStamp::handlerName).toList());
    }

    @Test
    void sharesBatchesBetweenThreads() {
        SumHandler handler = new SumHandler("13", "77");
        TestApp app = app(handler, 200);

        app.consume(bus -> new ConcurrentExecutionStrategy(bus, 8), 8, "async");

        assertEquals(200, handler.sizes.stream().mapToInt(Integer::intValue).sum());
        assertEquals(198, async(app).getAcknowledged().size());
        assertEquals(2, async(app).getRejected().size());
        assertEquals(0, async(app).getMessageCount());
    }

    @Test
    void settlesMessagesAcknowledgedByAnotherThread() {
        ExecutorService thread = Executors.newSingleThreadExecutor();
        AbstractBatchHandler<DummyMessage, Integer> handler = new AbstractBatchHandler<>() {
            @Override
            protected void process(List<Job<DummyMessage, Integer>> jobs) {
                thread.submit(() -> jobs.forEach(job -> job.acknowledger().ack(1)));
            }

            @Override
            protected int getBatchSize() {
                return 2;
            }
        };
        TestApp app = app(handler, 2);
        SimpleEventDispatcher events = SimpleEventDispatcher.scopedFrom(app.events);
        AtomicInteger settled = new AtomicInteger();
        events.addListener(WorkerMessageHandledEvent.class, event -> settled.incrementAndGet());
        events.addListener(WorkerRunningEvent.class, event -> {
            if (settled.get() == 2) {
                event.getWorker().stop();
            }
        });

        Worker.builder(app.bus()).receiver("async", async(app)).eventDispatcher(events).build().run(WorkerOptions.DEFAULTS.withSleep(Duration.ofMillis(5)));

        thread.shutdown();
        assertEquals(0, async(app).getMessageCount());
    }
}
