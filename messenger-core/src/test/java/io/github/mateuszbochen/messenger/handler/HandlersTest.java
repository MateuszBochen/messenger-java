/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.handler;

import static org.junit.jupiter.api.Assertions.*;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.annotation.AsMessageHandler;
import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import io.github.mateuszbochen.messenger.exception.LogicException;
import io.github.mateuszbochen.messenger.fixtures.DummyMessage;
import io.github.mateuszbochen.messenger.fixtures.DummyMessageInterface;
import io.github.mateuszbochen.messenger.fixtures.SecondMessage;
import io.github.mateuszbochen.messenger.stamp.BusNameStamp;
import io.github.mateuszbochen.messenger.stamp.ReceivedStamp;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

class HandlersTest {

    static class MethodHandlers {
        final List<Object> calls = new ArrayList<>();

        @AsMessageHandler(priority = 5)
        void onDummy(DummyMessage message, Envelope envelope, BusNameStamp busName) {
            calls.add(message);
            calls.add(envelope.getMessage());
            calls.add(busName);
        }

        @AsMessageHandler(fromTransport = "async")
        public String onSecond(SecondMessage message) {
            return "second";
        }
    }

    static class TypedHandler extends AbstractTypedHandler<DummyMessage> {
    }

    abstract static class AbstractTypedHandler<T> implements MessageHandler<T, String> {
        @Override
        public String handle(T message) {
            return "typed";
        }
    }

    @AsMessageHandler(method = "first")
    @AsMessageHandler(method = "second", handles = DummyMessage.class)
    static class CustomMethods {
        void first(SecondMessage message) {
        }

        void second(Object message) {
        }
    }

    @Test
    void discoversAnnotatedMethods() throws Throwable {
        MethodHandlers target = new MethodHandlers();
        List<HandlerRegistration> registrations = HandlerRegistration.discover(target);

        assertEquals(Set.of(DummyMessage.class, SecondMessage.class), registrations.stream().map(HandlerRegistration::messageType).collect(Collectors.toSet()));
        HandlerDescriptor descriptor = registrations.stream().filter(r -> r.messageType() == DummyMessage.class).findFirst().orElseThrow().descriptor();
        assertEquals(MethodHandlers.class.getName() + "::onDummy", descriptor.getName());
        assertEquals(5, descriptor.getOptions().priority());

        DummyMessage message = new DummyMessage("x");
        descriptor.invoke(new Envelope(message, new BusNameStamp("bus")), null, List.of());
        assertEquals(List.of(message, message, new BusNameStamp("bus")), target.calls);
        assertThrows(LogicException.class, () -> descriptor.invoke(new Envelope(message), null, List.of()));
    }

    @Test
    void guessesTheTypeOfGenericHandlers() {
        assertEquals(DummyMessage.class, HandlerRegistration.discover(new TypedHandler()).get(0).messageType());
        LogicException e = assertThrows(LogicException.class, () -> HandlerRegistration.discover((MessageHandler<DummyMessage, Void>) message -> null));
        assertTrue(e.getMessage().contains("cannot be guessed"));
    }

    @Test
    void discoversMethodsNamedByTheClassAnnotation() {
        assertEquals(List.of(SecondMessage.class, DummyMessage.class), HandlerRegistration.discover(new CustomMethods()).stream().map(HandlerRegistration::messageType).toList());
    }

    @Test
    void refusesLambdasWithoutName() {
        assertThrows(InvalidArgumentException.class, () -> HandlerDescriptor.of((MessageHandler<DummyMessage, Void>) message -> null));
    }

    @Test
    void looksUpTheHierarchyThenTheWildcards() {
        Map<String, List<HandlerDescriptor>> handlers = new HashMap<>();
        handlers.put("*", List.of(named("any")));
        handlers.put("io.github.*", List.of(named("wide")));
        handlers.put(DummyMessage.class.getPackageName() + ".*", List.of(named("package")));
        handlers.put(DummyMessageInterface.class.getName(), List.of(named("interface")));
        handlers.put(DummyMessage.class.getName(), List.of(named("class"), named("any")));

        List<HandlerDescriptor> found = new DefaultHandlersLocator(handlers).getHandlers(new Envelope(new DummyMessage("x")));

        assertEquals(List.of("class", "any", "interface", "package", "wide"), found.stream().map(HandlerDescriptor::getName).toList());
    }

    @Test
    void filtersByTransport() {
        HandlerDescriptor descriptor = HandlerDescriptor.of("h", message -> null, HandlerOptions.DEFAULTS.withFromTransport("async"));
        HandlersLocator locator = DefaultHandlersLocator.of(DummyMessage.class, descriptor);

        assertEquals(1, locator.getHandlers(new Envelope(new DummyMessage("x"))).size());
        assertEquals(1, locator.getHandlers(new Envelope(new DummyMessage("x"), new ReceivedStamp("async"))).size());
        assertEquals(0, locator.getHandlers(new Envelope(new DummyMessage("x"), new ReceivedStamp("other"))).size());
    }

    private static HandlerDescriptor named(String name) {
        return HandlerDescriptor.of(name, message -> null, HandlerOptions.DEFAULTS);
    }
}
