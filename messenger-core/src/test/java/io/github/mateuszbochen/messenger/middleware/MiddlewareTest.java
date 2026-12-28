/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.middleware;

import static org.junit.jupiter.api.Assertions.*;

import io.github.mateuszbochen.messenger.DefaultMessageBus;
import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.MessageBus;
import io.github.mateuszbochen.messenger.event.EventDispatcher;
import io.github.mateuszbochen.messenger.exception.DelayedMessageHandlingException;
import io.github.mateuszbochen.messenger.exception.HandlerFailedException;
import io.github.mateuszbochen.messenger.exception.InvalidMessageSignatureException;
import io.github.mateuszbochen.messenger.exception.NoHandlerForMessageException;
import io.github.mateuszbochen.messenger.exception.ValidationFailedException;
import io.github.mateuszbochen.messenger.fixtures.DummyMessage;
import io.github.mateuszbochen.messenger.fixtures.FailureNotice;
import io.github.mateuszbochen.messenger.fixtures.RecordingHandler;
import io.github.mateuszbochen.messenger.fixtures.SecondMessage;
import io.github.mateuszbochen.messenger.fixtures.TestApp;
import io.github.mateuszbochen.messenger.handler.HandlerDescriptor;
import io.github.mateuszbochen.messenger.handler.HandlerOptions;
import io.github.mateuszbochen.messenger.message.DefaultStampsProvider;
import io.github.mateuszbochen.messenger.stamp.BusNameStamp;
import io.github.mateuszbochen.messenger.stamp.CausationStamp;
import io.github.mateuszbochen.messenger.stamp.CorrelationStamp;
import io.github.mateuszbochen.messenger.stamp.DelayStamp;
import io.github.mateuszbochen.messenger.stamp.DispatchAfterCurrentBusStamp;
import io.github.mateuszbochen.messenger.stamp.HandledStamp;
import io.github.mateuszbochen.messenger.stamp.MessageIdStamp;
import io.github.mateuszbochen.messenger.stamp.ReceivedStamp;
import io.github.mateuszbochen.messenger.stamp.Stamp;
import io.github.mateuszbochen.messenger.stamp.TrustStamp;
import io.github.mateuszbochen.messenger.stamp.ValidationStamp;
import jakarta.validation.Validation;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.groups.Default;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

class MiddlewareTest {

    record WithDefaults() implements DefaultStampsProvider {
        @Override
        public Collection<? extends Stamp> getDefaultStamps() {
            return List.of(new DelayStamp(9), new BusNameStamp("mine"));
        }
    }

    record Validated(@NotBlank String name) {
    }

    @Test
    void addsDefaultStampsUnlessPresent() {
        Envelope envelope = new DefaultMessageBus(new AddDefaultStampsMiddleware()).dispatch(new WithDefaults(), new DelayStamp(1));

        assertEquals(List.of(new DelayStamp(1)), envelope.all(DelayStamp.class));
        assertEquals("mine", envelope.last(BusNameStamp.class).busName());
    }

    @Test
    void validatesMessages() {
        ValidationMiddleware middleware = new ValidationMiddleware(Validation.buildDefaultValidatorFactory().getValidator());
        MessageBus bus = new DefaultMessageBus(middleware);

        bus.dispatch(new Validated("ok"));
        assertEquals(1, assertThrows(ValidationFailedException.class, () -> bus.dispatch(new Validated(""))).getViolations().size());
        bus.dispatch(new Validated(""), ValidationStamp.of(DefaultStampsProvider.class));
        assertThrows(ValidationFailedException.class, () -> bus.dispatch(new Validated(""), ValidationStamp.of(Default.class)));
    }

    @Test
    void handlesMessagesAfterTheCurrentBus() {
        List<String> calls = new ArrayList<>();
        TestApp app = new TestApp();
        app.customMiddleware.add((envelope, stack) -> {
            calls.add("begin " + envelope.getMessage().getClass().getSimpleName());
            Envelope result = stack.next().handle(envelope, stack);
            calls.add("commit " + envelope.getMessage().getClass().getSimpleName());

            return result;
        });
        app.handle(DummyMessage.class, "outer", message -> {
            app.bus().dispatch(new FailureNotice("event"), new DispatchAfterCurrentBusStamp());
            calls.add("outer");

            return null;
        }).handle(FailureNotice.class, "event", message -> calls.add("event"));

        app.bus().dispatch(new DummyMessage("x"));

        assertEquals(List.of("begin DummyMessage", "outer", "commit DummyMessage", "begin FailureNotice", "event", "commit FailureNotice"), calls);
    }

    @Test
    void dropsTheDelayedMessagesOfAFailedDispatch() {
        TestApp app = new TestApp();
        RecordingHandler event = new RecordingHandler();
        app.handle(DummyMessage.class, "outer", message -> {
            app.bus().dispatch(new FailureNotice("event"), new DispatchAfterCurrentBusStamp());
            throw new IllegalStateException("no");
        }).handle(FailureNotice.class, "event", event);

        assertThrows(HandlerFailedException.class, () -> app.bus().dispatch(new DummyMessage("x")));
        assertTrue(event.handled.isEmpty());
        // nothing is left for the next dispatch of this thread
        app.bus().dispatch(new FailureNotice("direct"));
        assertEquals(List.of(new FailureNotice("direct")), event.handled);
    }

    @Test
    void reportsTheFailuresOfDelayedMessages() {
        TestApp app = new TestApp();
        app.handle(DummyMessage.class, "outer", message -> app.bus().dispatch(new FailureNotice("event"), new DispatchAfterCurrentBusStamp()))
            .handle(FailureNotice.class, "event", new RecordingHandler(1, () -> new IllegalStateException("later")));

        DelayedMessageHandlingException e = assertThrows(DelayedMessageHandlingException.class, () -> app.bus().dispatch(new DummyMessage("x")));
        assertEquals("later", e.getWrappedExceptions(IllegalStateException.class, true).get(0).getMessage());
    }

    @Test
    void propagatesTheFlowContext() {
        TestApp app = new TestApp();
        List<Envelope> seen = new ArrayList<>();
        app.customMiddleware.add((envelope, stack) -> {
            seen.add(envelope);

            return stack.next().handle(envelope, stack);
        });
        app.handle(DummyMessage.class, "outer", message -> {
            app.bus().dispatch(new FailureNotice("nested"));
            app.bus().dispatch(new FailureNotice("after"), new DispatchAfterCurrentBusStamp());

            return null;
        }).handle(FailureNotice.class, "nested", message -> "after".equals(((FailureNotice) message).text()) ? app.bus().dispatch(new SecondMessage(1, null)) : null)
            .handle(SecondMessage.class, "second", message -> null);

        app.bus().dispatch(new DummyMessage("x"), new CorrelationStamp("flow"));

        assertEquals(4, seen.size());
        seen.forEach(envelope -> assertEquals("flow", envelope.last(CorrelationStamp.class).id()));
        assertFalse(seen.get(0).has(CausationStamp.class));
        String outerId = seen.get(0).last(MessageIdStamp.class).id();
        assertEquals(outerId, seen.get(1).last(CausationStamp.class).id());
        assertEquals(outerId, seen.get(2).last(CausationStamp.class).id());
        assertEquals(seen.get(2).last(MessageIdStamp.class).id(), seen.get(3).last(CausationStamp.class).id());
    }

    @Test
    void failsWithoutHandler() {
        assertThrows(NoHandlerForMessageException.class, () -> new TestApp().bus().dispatch(new DummyMessage("x")));
        new DefaultMessageBus(new HandleMessageMiddleware(envelope -> List.of(), true, EventDispatcher.none())).dispatch(new DummyMessage("x"));
    }

    @Test
    void runsAllHandlersAndCollectsTheirFailures() {
        RecordingHandler last = new RecordingHandler();
        TestApp app = new TestApp().handle(DummyMessage.class, "a", new RecordingHandler(1, () -> new IllegalStateException("a")))
            .handle(DummyMessage.class, "b", new RecordingHandler(1, () -> new IOException("b"))).handle(DummyMessage.class, "c", last);

        HandlerFailedException e = assertThrows(HandlerFailedException.class, () -> app.bus().dispatch(new DummyMessage("x")));

        assertEquals(List.of("a", "b"), List.copyOf(e.getWrappedExceptions().keySet()));
        assertEquals(1, last.handled.size());
        assertEquals("c", e.getEnvelope().last(HandledStamp.class).handlerName());
    }

    @Test
    void requiresAVerifiedSignature() {
        TestApp app = new TestApp().handle(DummyMessage.class, HandlerDescriptor.of("signed", message -> null, HandlerOptions.DEFAULTS.withSign(true)));

        app.bus().dispatch(new DummyMessage("local"));
        app.bus().dispatch(new DummyMessage("x"), new ReceivedStamp("async"), TrustStamp.trusted());
        HandlerFailedException e = assertThrows(HandlerFailedException.class, () -> app.bus().dispatch(new DummyMessage("x"), new ReceivedStamp("async")));
        assertInstanceOf(InvalidMessageSignatureException.class, e.getCause());
    }

    @Test
    void measuresMiddleware() {
        List<String> events = new ArrayList<>();
        Stopwatch stopwatch = new Stopwatch() {
            @Override
            public void start(String event, String category) {
                events.add("+" + event);
            }

            @Override
            public void stop(String event) {
                events.add("-" + event);
            }
        };

        new DefaultMessageBus(new TraceableMiddleware(stopwatch, "bus"), new AddDefaultStampsMiddleware()).dispatch(new DummyMessage("x"));

        String name = "\"" + AddDefaultStampsMiddleware.class.getName() + "\" on \"bus\"";
        assertEquals(List.of("+" + name, "-" + name, "+Tail on \"bus\"", "-Tail on \"bus\""), events);
    }
}
