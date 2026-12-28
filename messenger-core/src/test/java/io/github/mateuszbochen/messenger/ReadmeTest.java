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

import io.github.mateuszbochen.messenger.annotation.AsMessage;
import io.github.mateuszbochen.messenger.annotation.AsMessageHandler;
import io.github.mateuszbochen.messenger.event.EventDispatcher;
import io.github.mateuszbochen.messenger.event.SimpleEventDispatcher;
import io.github.mateuszbochen.messenger.handler.DefaultHandlersLocator;
import io.github.mateuszbochen.messenger.handler.HandlerDescriptor;
import io.github.mateuszbochen.messenger.handler.HandlerRegistration;
import io.github.mateuszbochen.messenger.listener.StopWorkerOnMessageLimitListener;
import io.github.mateuszbochen.messenger.middleware.HandleMessageMiddleware;
import io.github.mateuszbochen.messenger.middleware.SendMessageMiddleware;
import io.github.mateuszbochen.messenger.stamp.DelayStamp;
import io.github.mateuszbochen.messenger.transport.DefaultSendersLocator;
import io.github.mateuszbochen.messenger.transport.SendersLocator;
import io.github.mateuszbochen.messenger.transport.Transport;
import io.github.mateuszbochen.messenger.transport.memory.InMemoryTransport;
import io.github.mateuszbochen.messenger.transport.serialization.JacksonMessageSerializer;
import io.github.mateuszbochen.messenger.transport.serialization.MessageSerializer;
import io.github.mateuszbochen.messenger.transport.serialization.MessageTypes;
import io.github.mateuszbochen.messenger.util.ServiceLocator;
import io.github.mateuszbochen.messenger.worker.Worker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Keeps the example of the README working. */
@Timeout(30)
class ReadmeTest {

    @AsMessage
    record OrderPlaced(String orderId) {
    }

    static class SendConfirmation {
        final List<String> sent = new ArrayList<>();

        @AsMessageHandler
        void on(OrderPlaced order) {
            sent.add(order.orderId());
        }
    }

    @Test
    void example() {
        SendConfirmation sendConfirmation = new SendConfirmation();

        MessageSerializer serializer = new JacksonMessageSerializer(MessageTypes.builder().build());
        Transport async = new InMemoryTransport(serializer);
        SendersLocator senders = new DefaultSendersLocator(Map.of(OrderPlaced.class.getName(), List.of("async")), ServiceLocator.of(Map.of("async", async)));

        Map<String, List<HandlerDescriptor>> handlers = new HashMap<>();
        for (HandlerRegistration registration : HandlerRegistration.discover(sendConfirmation)) {
            handlers.computeIfAbsent(registration.messageType().getName(), type -> new ArrayList<>()).add(registration.descriptor());
        }

        MessageBus bus = new DefaultMessageBus(new SendMessageMiddleware(senders), new HandleMessageMiddleware(new DefaultHandlersLocator(handlers)));

        bus.dispatch(new OrderPlaced("42"), DelayStamp.delayFor(Duration.ofMillis(20)));

        Worker.builder(bus).receiver("async", async).eventDispatcher(stopAfterOneMessage()).build().run();
        assertEquals(List.of("42"), sendConfirmation.sent);
    }

    private static EventDispatcher stopAfterOneMessage() {
        SimpleEventDispatcher events = new SimpleEventDispatcher();
        events.addSubscriber(new StopWorkerOnMessageLimitListener(1));

        return events;
    }
}
