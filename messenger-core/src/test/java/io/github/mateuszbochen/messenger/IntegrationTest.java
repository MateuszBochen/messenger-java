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

import io.github.mateuszbochen.messenger.event.SyncMessageFailedEvent;
import io.github.mateuszbochen.messenger.event.SyncMessageRetryingEvent;
import io.github.mateuszbochen.messenger.event.WorkerMessageFailedEvent;
import io.github.mateuszbochen.messenger.exception.HandlerFailedException;
import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import io.github.mateuszbochen.messenger.exception.LogicException;
import io.github.mateuszbochen.messenger.fixtures.DummyMessage;
import io.github.mateuszbochen.messenger.fixtures.FailureNotice;
import io.github.mateuszbochen.messenger.fixtures.RecordingHandler;
import io.github.mateuszbochen.messenger.fixtures.SecondMessage;
import io.github.mateuszbochen.messenger.fixtures.TestApp;
import io.github.mateuszbochen.messenger.handler.HandlerDescriptor;
import io.github.mateuszbochen.messenger.handler.HandlerOptions;
import io.github.mateuszbochen.messenger.inbox.Inbox;
import io.github.mateuszbochen.messenger.retry.MultiplierRetryStrategy;
import io.github.mateuszbochen.messenger.stamp.ChainStamp;
import io.github.mateuszbochen.messenger.stamp.DeduplicateStamp;
import io.github.mateuszbochen.messenger.stamp.DelayStamp;
import io.github.mateuszbochen.messenger.stamp.DispatchAfterCurrentBusStamp;
import io.github.mateuszbochen.messenger.stamp.DispatchOnFailureStamp;
import io.github.mateuszbochen.messenger.stamp.ErrorDetailsStamp;
import io.github.mateuszbochen.messenger.stamp.FailedMessageStamp;
import io.github.mateuszbochen.messenger.stamp.MessageIdStamp;
import io.github.mateuszbochen.messenger.stamp.OutboxStamp;
import io.github.mateuszbochen.messenger.stamp.SenderStamp;
import io.github.mateuszbochen.messenger.stamp.SentToFailureTransportStamp;
import io.github.mateuszbochen.messenger.transport.OutboxSender;
import io.github.mateuszbochen.messenger.transport.memory.InMemoryTransport;
import io.github.mateuszbochen.messenger.transport.serialization.SigningSerializer;
import io.github.mateuszbochen.messenger.transport.sync.SyncTransportFactory;
import io.github.mateuszbochen.messenger.util.ServiceLocator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/** Checks how the middleware, the transports and the worker work together. */
@Timeout(30)
class IntegrationTest {

    @Test
    void runsAChainStepByStep() {
        TestApp app = new TestApp().route(DummyMessage.class, "async");
        InMemoryTransport async = app.transport("async");
        app.retryStrategies.put("async", new MultiplierRetryStrategy(1, 0, 1, 0, 0));
        List<Object> steps = new ArrayList<>();
        AtomicBoolean failOnce = new AtomicBoolean(true);
        app.handle(DummyMessage.class, "first", steps::add).handle(SecondMessage.class, "second", message -> {
            if (failOnce.getAndSet(false)) {
                throw new IllegalStateException("once");
            }

            return steps.add(message);
        }).handle(FailureNotice.class, "third", steps::add);

        app.bus().dispatch(ChainStamp.envelope(new DummyMessage("1"), new SecondMessage(2, null), new FailureNotice("3")));
        assertEquals(1, async.getMessageCount());
        app.consume("async");

        // a step without a route is sent to the transport of the previous one, so it is retried on its own
        assertEquals(List.of(new DummyMessage("1"), new SecondMessage(2, null), new FailureNotice("3")), steps);
        assertEquals(4, async.getSent().size());
    }

    @Test
    void dispatchesTheFailureMessageInsteadOfUsingTheFailureTransport() {
        TestApp app = new TestApp().route(DummyMessage.class, "async");
        app.transport("async");
        InMemoryTransport failed = app.transport("failed");
        app.failureTransports.put("async", "failed");
        List<Envelope> notices = new ArrayList<>();
        app.customMiddleware.add((envelope, stack) -> {
            if (envelope.getMessage() instanceof FailureNotice) {
                notices.add(envelope);
            }

            return stack.next().handle(envelope, stack);
        });
        app.handle(DummyMessage.class, "h", new RecordingHandler(1, () -> new IllegalStateException("no"))).handle(FailureNotice.class, "n", message -> null);

        app.bus().dispatch(new DummyMessage("x"), new DispatchOnFailureStamp(new FailureNotice("failed")));
        app.consume("async");

        assertEquals(0, failed.getMessageCount());
        assertEquals(new DummyMessage("x"), notices.get(0).last(FailedMessageStamp.class).message());
        assertEquals("no", notices.get(0).last(ErrorDetailsStamp.class).exceptionMessage());
    }

    @Test
    void dispatchesTheFailureMessageOfASynchronousMessage() {
        RecordingHandler notices = new RecordingHandler();
        TestApp app = new TestApp().handle(DummyMessage.class, "h", new RecordingHandler(1, () -> new IllegalStateException("no"))).handle(FailureNotice.class, "n", notices);

        assertThrows(HandlerFailedException.class, () -> app.bus().dispatch(new DummyMessage("x"), new DispatchOnFailureStamp(new FailureNotice("failed"))));
        assertEquals(List.of(new FailureNotice("failed")), notices.handled);
    }

    record Priority(int value) implements SenderStamp {
    }

    @Test
    void forwardsMessagesThroughAnOutbox() {
        TestApp app = new TestApp().route(DummyMessage.class, "target");
        InMemoryTransport outbox = app.transport("target.outbox");
        InMemoryTransport target = new InMemoryTransport(null, app.clock);
        app.transports.put("target", target);
        app.senders.put("target", new OutboxSender(target, outbox, "target", "target.outbox"));
        RecordingHandler handler = new RecordingHandler();
        app.handle(DummyMessage.class, "h", handler);

        app.bus().dispatch(new DummyMessage("x"), new Priority(7), new DelayStamp(1000));
        assertEquals(1, outbox.getMessageCount());
        assertEquals(0, target.getMessageCount());
        app.clock.advance(Duration.ofSeconds(1));
        app.consume("target.outbox");

        assertEquals(0, outbox.getMessageCount());
        assertTrue(handler.handled.isEmpty());
        Envelope forwarded = target.all(null).get(0);
        assertEquals(new Priority(7), forwarded.last(Priority.class));
        assertFalse(forwarded.has(OutboxStamp.class));
        assertFalse(forwarded.has(DelayStamp.class));
        app.consume("target");
        assertEquals(List.of(new DummyMessage("x")), handler.handled);
    }

    @Test
    void doesNotForwardAForgedOutboxStamp() {
        TestApp app = new TestApp();
        InMemoryTransport outbox = app.transport("target.outbox");
        InMemoryTransport target = new InMemoryTransport(null, app.clock);
        app.transports.put("target", target);
        app.senders.put("target", new OutboxSender(target, outbox, "target", "target.outbox"));
        InMemoryTransport other = app.transport("other");
        RecordingHandler handler = new RecordingHandler();
        app.handle(DummyMessage.class, "h", handler);

        other.send(new Envelope(new DummyMessage("x"), new OutboxStamp("target", Map.of())));
        app.consume("other");

        assertEquals(0, target.getMessageCount());
        assertEquals(1, handler.handled.size());
    }

    @Test
    void deduplicatesPendingMessages() {
        TestApp app = new TestApp().route(DummyMessage.class, "async");
        InMemoryTransport async = app.transport("async");
        RecordingHandler handler = new RecordingHandler();
        app.handle(DummyMessage.class, "h", handler);

        app.bus().dispatch(new DummyMessage("1"), DeduplicateStamp.of("key"));
        app.bus().dispatch(new DummyMessage("2"), DeduplicateStamp.of("key"));
        app.bus().dispatch(new DummyMessage("3"), DeduplicateStamp.of("other"));
        assertEquals(2, async.getMessageCount());
        app.consume("async");
        app.bus().dispatch(new DummyMessage("4"), DeduplicateStamp.of("key"));

        assertEquals(1, async.getMessageCount());
        assertEquals(List.of(new DummyMessage("1"), new DummyMessage("3")), handler.handled);
    }

    @Test
    void releasesTheDeduplicationKeyOnceTheMessageFailedForGood() {
        TestApp app = new TestApp().route(DummyMessage.class, "async");
        InMemoryTransport async = app.transport("async");
        app.retryStrategies.put("async", new MultiplierRetryStrategy(1, 1000, 1, 0, 0));
        app.handle(DummyMessage.class, "h", new RecordingHandler(2, () -> new IllegalStateException("no")));

        app.bus().dispatch(new DummyMessage("1"), DeduplicateStamp.of("key"));
        app.consume("async");
        app.bus().dispatch(new DummyMessage("2"), DeduplicateStamp.of("key"));
        assertEquals(1, async.getMessageCount(), "the key is held while the message waits for its retry");
        app.clock.advance(Duration.ofSeconds(1));
        app.consume("async");
        app.bus().dispatch(new DummyMessage("3"), DeduplicateStamp.of("key"));

        assertEquals(1, async.getMessageCount());
    }

    @Test
    void handlesARecordedMessageOnce() {
        TestApp app = new TestApp();
        InMemoryTransport async = app.transport("async");
        Set<String> records = new HashSet<>();
        app.inboxes.put("async", new Inbox() {
            @Override
            public boolean record(String consumer, String messageId) {
                return records.add(consumer + messageId);
            }

            @Override
            public void forget(String consumer, String messageId) {
                records.remove(consumer + messageId);
            }
        });
        RecordingHandler handler = new RecordingHandler();
        app.handle(DummyMessage.class, "h", handler);

        for (int i = 0; i < 2; i++) {
            async.send(new Envelope(new DummyMessage("x"), new MessageIdStamp("same")));
        }
        app.consume("async");

        assertEquals(1, handler.handled.size());
        assertEquals(2, async.getAcknowledged().size());
    }

    @Test
    void refusesToLoseAMessageDispatchedAfterAnInboxTransaction() {
        TestApp app = new TestApp();
        InMemoryTransport async = app.transport("async");
        app.inboxes.put("async", new Inbox() {
            @Override
            public boolean record(String consumer, String messageId) {
                return true;
            }

            @Override
            public void forget(String consumer, String messageId) {
            }
        });
        app.handle(DummyMessage.class, "h", message -> app.bus().dispatch(new FailureNotice("x"), new DispatchAfterCurrentBusStamp()));
        List<Throwable> errors = new ArrayList<>();
        app.events.addListener(WorkerMessageFailedEvent.class, event -> errors.add(event.getThrowable().getCause()));

        async.send(new Envelope(new DummyMessage("x"), new MessageIdStamp("1")));
        app.consume("async");

        assertInstanceOf(LogicException.class, errors.get(0));
    }

    @Test
    void retriesAndFailsOverSynchronously() {
        InMemoryTransport failed = new InMemoryTransport();
        RecordingHandler handler = new RecordingHandler(5, () -> new IllegalStateException("no"));
        TestApp app = new TestApp().route(DummyMessage.class, "sync").handle(DummyMessage.class, "h", handler);
        List<Object> events = new ArrayList<>();
        app.events.addListener(SyncMessageFailedEvent.class, events::add);
        app.events.addListener(SyncMessageRetryingEvent.class, events::add);
        SyncTransportFactory factory = new SyncTransportFactory((message, stamps) -> app.bus().dispatch(message, stamps),
            ServiceLocator.of(Map.of("sync", new MultiplierRetryStrategy(2, 1000, 1, 0, 0))), ServiceLocator.of(Map.of("sync", failed)), app.events);
        app.transports.put("sync", factory.createTransport("sync://?retry=1&failure_transport=1", Map.of("transport_name", "sync"), null));

        Envelope envelope = app.bus().dispatch(new DummyMessage("x"));

        assertEquals(3, handler.handled.size());
        assertEquals(5, events.size());
        assertTrue(envelope.has(SentToFailureTransportStamp.class));
        assertEquals(1, failed.getMessageCount());

        app.transports.put("sync", factory.createTransport("sync://", Map.of("transport_name", "sync"), null));
        assertThrows(HandlerFailedException.class, () -> app.bus().dispatch(new DummyMessage("y")));
        assertThrows(InvalidArgumentException.class, () -> factory.createTransport("sync://?retry=maybe", Map.of(), null));
    }

    @Test
    void keepsSignedMessagesVerifiableThroughRetriesAndFailures() {
        TestApp app = new TestApp().route(DummyMessage.class, "async");
        app.transport("async", new SigningSerializer(TestApp.serializer(), "secret"));
        InMemoryTransport failed = app.transport("failed", new SigningSerializer(TestApp.serializer(), List.of("secret"), "sha256", true));
        app.retryStrategies.put("async", new MultiplierRetryStrategy(1, 0, 1, 0, 0));
        app.failureTransports.put("async", "failed");
        RecordingHandler handler = new RecordingHandler(2, () -> new IllegalStateException("no"));
        app.handle(DummyMessage.class, HandlerDescriptor.of("signed", handler, HandlerOptions.DEFAULTS.withSign(true)));

        app.bus().dispatch(new DummyMessage("x"));
        app.consume("async");
        assertEquals(1, failed.getMessageCount());
        app.consume("failed");

        assertEquals(3, handler.handled.size());
        assertEquals(1, failed.getAcknowledged().size());
    }
}
