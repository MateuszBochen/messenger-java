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

import io.github.mateuszbochen.messenger.exception.HandlerFailedException;
import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import io.github.mateuszbochen.messenger.exception.LogicException;
import io.github.mateuszbochen.messenger.fixtures.DummyMessage;
import io.github.mateuszbochen.messenger.fixtures.DummyMessageInterface;
import io.github.mateuszbochen.messenger.fixtures.FailureNotice;
import io.github.mateuszbochen.messenger.fixtures.TestApp;
import io.github.mateuszbochen.messenger.handler.DefaultHandlersLocator;
import io.github.mateuszbochen.messenger.handler.HandlerDescriptor;
import io.github.mateuszbochen.messenger.handler.HandlerOptions;
import io.github.mateuszbochen.messenger.handler.HandlersLocator;
import io.github.mateuszbochen.messenger.middleware.HandleMessageMiddleware;
import io.github.mateuszbochen.messenger.middleware.Middleware;
import io.github.mateuszbochen.messenger.stamp.BusNameStamp;
import io.github.mateuszbochen.messenger.stamp.DelayStamp;
import io.github.mateuszbochen.messenger.stamp.ReceivedStamp;
import io.github.mateuszbochen.messenger.util.ServiceLocator;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

class MessageBusTest {

    @Test
    void callsTheMiddlewareInOrder() {
        List<String> calls = new ArrayList<>();
        MessageBus bus = new DefaultMessageBus(named("a", calls), named("b", calls));

        Envelope envelope = bus.dispatch(new DummyMessage("x"), new DelayStamp(5));

        assertEquals(List.of("a", "b"), calls);
        assertEquals(new DelayStamp(5), envelope.last(DelayStamp.class));
    }

    @Test
    void refusesOtherMessageTypes() {
        MessageBus bus = new DefaultMessageBus(List.of(), List.of(DummyMessageInterface.class), false);

        bus.dispatch(new DummyMessage("ok"));
        assertThrows(InvalidArgumentException.class, () -> bus.dispatch(new FailureNotice("x")));
        // a worker is not concerned
        bus.dispatch(new FailureNotice("x"), new ReceivedStamp("async"));
    }

    @Test
    void unwrapsTheExceptionOfASingleHandler() {
        HandlersLocator failing = DefaultHandlersLocator.of(DummyMessage.class, HandlerDescriptor.of("h", message -> {
            throw new IOException("disk");
        }, HandlerOptions.DEFAULTS));
        HandleMessageMiddleware middleware = new HandleMessageMiddleware(failing);

        assertThrows(HandlerFailedException.class, () -> new DefaultMessageBus(middleware).dispatch(new DummyMessage("x")));
        assertThrows(IOException.class, () -> new DefaultMessageBus(List.of(middleware), List.of(), true).dispatch(new DummyMessage("x")));
    }

    @Test
    void returnsTheResultOfTheOnlyHandler() {
        TestApp app = new TestApp().handle(DummyMessage.class, "one", message -> 42);
        HandlingBus handlingBus = new HandlingBus(app.bus());

        int result = handlingBus.handle(new DummyMessage("x"));
        assertEquals(42, result);

        TestApp two = new TestApp().handle(DummyMessage.class, "one", message -> 1).handle(DummyMessage.class, "two", message -> 2);
        assertThrows(LogicException.class, () -> new HandlingBus(two.bus()).handle(new DummyMessage("x")));
    }

    @Test
    void routesToTheBusOfTheStamp() {
        List<String> calls = new ArrayList<>();
        RoutableMessageBus bus = new RoutableMessageBus(ServiceLocator.of(Map.of("commands", new DefaultMessageBus(named("commands", calls)))));

        bus.dispatch(new Envelope(new DummyMessage("x"), new BusNameStamp("commands")));

        assertEquals(List.of("commands"), calls);
        assertThrows(InvalidArgumentException.class, () -> bus.dispatch(new DummyMessage("x")));
        assertThrows(InvalidArgumentException.class, () -> bus.dispatch(new Envelope(new DummyMessage("x"))));
        assertThrows(InvalidArgumentException.class, () -> bus.dispatch(new Envelope(new DummyMessage("x"), new BusNameStamp("other"))));
    }

    @Test
    void tracesTheDispatches() {
        TraceableMessageBus bus = new TraceableMessageBus(new DefaultMessageBus());

        bus.dispatch(new DummyMessage("x"));

        assertEquals(new DummyMessage("x"), bus.getDispatchedMessages().get(0).message());
        assertEquals(MessageBusTest.class.getName(), bus.getDispatchedMessages().get(0).caller().getClassName());
    }

    private static Middleware named(String name, List<String> calls) {
        return (envelope, stack) -> {
            calls.add(name);

            return stack.next().handle(envelope, stack);
        };
    }
}
