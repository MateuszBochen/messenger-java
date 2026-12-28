/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.fixtures;

import io.github.mateuszbochen.messenger.DefaultMessageBus;
import io.github.mateuszbochen.messenger.MessageBus;
import io.github.mateuszbochen.messenger.event.SimpleEventDispatcher;
import io.github.mateuszbochen.messenger.execution.ExecutionStrategy;
import io.github.mateuszbochen.messenger.execution.SyncExecutionStrategy;
import io.github.mateuszbochen.messenger.handler.DefaultHandlersLocator;
import io.github.mateuszbochen.messenger.handler.HandlerDescriptor;
import io.github.mateuszbochen.messenger.handler.HandlerOptions;
import io.github.mateuszbochen.messenger.handler.MessageHandler;
import io.github.mateuszbochen.messenger.inbox.Inbox;
import io.github.mateuszbochen.messenger.listener.AddErrorDetailsStampListener;
import io.github.mateuszbochen.messenger.listener.DispatchOnFailureListener;
import io.github.mateuszbochen.messenger.listener.ReleaseDeduplicationLockOnFailureListener;
import io.github.mateuszbochen.messenger.listener.SendFailedMessageForRetryListener;
import io.github.mateuszbochen.messenger.listener.SendFailedMessageToFailureTransportListener;
import io.github.mateuszbochen.messenger.listener.StopWorkerOnStopSignalListener;
import io.github.mateuszbochen.messenger.lock.InMemoryLockStore;
import io.github.mateuszbochen.messenger.middleware.AddBusNameStampMiddleware;
import io.github.mateuszbochen.messenger.middleware.AddDefaultStampsMiddleware;
import io.github.mateuszbochen.messenger.middleware.ChainMiddleware;
import io.github.mateuszbochen.messenger.middleware.DecodeFailedMessageMiddleware;
import io.github.mateuszbochen.messenger.middleware.DeduplicateMiddleware;
import io.github.mateuszbochen.messenger.middleware.DispatchAfterCurrentBusMiddleware;
import io.github.mateuszbochen.messenger.middleware.DispatchOnFailureMiddleware;
import io.github.mateuszbochen.messenger.middleware.FailedMessageProcessingMiddleware;
import io.github.mateuszbochen.messenger.middleware.FlowContextMiddleware;
import io.github.mateuszbochen.messenger.middleware.HandleMessageMiddleware;
import io.github.mateuszbochen.messenger.middleware.InboxMiddleware;
import io.github.mateuszbochen.messenger.middleware.Middleware;
import io.github.mateuszbochen.messenger.middleware.RejectRedeliveredMessageMiddleware;
import io.github.mateuszbochen.messenger.middleware.SendMessageMiddleware;
import io.github.mateuszbochen.messenger.retry.RetryStrategy;
import io.github.mateuszbochen.messenger.transport.DefaultSendersLocator;
import io.github.mateuszbochen.messenger.transport.Sender;
import io.github.mateuszbochen.messenger.transport.Transport;
import io.github.mateuszbochen.messenger.transport.memory.InMemoryTransport;
import io.github.mateuszbochen.messenger.transport.serialization.JacksonMessageSerializer;
import io.github.mateuszbochen.messenger.transport.serialization.MessageSerializer;
import io.github.mateuszbochen.messenger.transport.serialization.MessageTypes;
import io.github.mateuszbochen.messenger.util.ServiceLocator;
import io.github.mateuszbochen.messenger.worker.Worker;
import io.github.mateuszbochen.messenger.worker.WorkerOptions;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** Wires a bus with the default middleware, transports and listeners, as the Spring Boot starter does. */
public final class TestApp {

    public final Map<String, Transport> transports = new LinkedHashMap<>();
    /** The senders that are not the transports themselves. */
    public final Map<String, Sender> senders = new HashMap<>();
    public final Map<String, List<String>> routing = new HashMap<>();
    public final Map<String, List<HandlerDescriptor>> handlers = new LinkedHashMap<>();
    public final Map<String, RetryStrategy> retryStrategies = new HashMap<>();
    public final Map<String, String> failureTransports = new HashMap<>();
    public final Map<String, Inbox> inboxes = new HashMap<>();
    public final Map<String, MessageSerializer> serializers = new HashMap<>();
    public final List<Middleware> customMiddleware = new ArrayList<>();
    public final SimpleEventDispatcher events = new SimpleEventDispatcher();
    public final InMemoryLockStore locks = new InMemoryLockStore();
    public final MutableClock clock = new MutableClock();
    private MessageBus bus;

    public static JacksonMessageSerializer serializer() {
        return new JacksonMessageSerializer(MessageTypes.builder().allowPackage("io.github.mateuszbochen.messenger").build());
    }

    public InMemoryTransport transport(String name) {
        return transport(name, serializer());
    }

    public InMemoryTransport transport(String name, MessageSerializer serializer) {
        InMemoryTransport transport = new InMemoryTransport(serializer, clock);
        transports.put(name, transport);
        serializers.put(name, serializer);

        return transport;
    }

    public TestApp route(Class<?> type, String... names) {
        routing.put(type.getName(), List.of(names));

        return this;
    }

    public TestApp handle(Class<?> type, HandlerDescriptor... descriptors) {
        handlers.computeIfAbsent(type.getName(), key -> new ArrayList<>()).addAll(List.of(descriptors));

        return this;
    }

    public TestApp handle(Class<?> type, String name, MessageHandler<?, ?> handler) {
        return handle(type, HandlerDescriptor.of(name, handler, HandlerOptions.DEFAULTS));
    }

    /** Creates the bus on the first call: configure everything before. */
    public MessageBus bus() {
        if (bus != null) {
            return bus;
        }
        ServiceLocator<Sender> sendersByName = new ServiceLocator<>() {
            @Override
            public boolean has(String name) {
                return transports.containsKey(name);
            }

            @Override
            public Sender get(String name) {
                return senders.getOrDefault(name, transports.get(name));
            }

            @Override
            public Set<String> names() {
                return transports.keySet();
            }
        };
        DefaultSendersLocator sendersLocator = new DefaultSendersLocator(routing, sendersByName);
        InboxMiddleware inbox = new InboxMiddleware(ServiceLocator.of(inboxes), failureTransports.values());
        MessageBus lazy = (message, stamps) -> bus().dispatch(message, stamps);
        List<Middleware> middleware = new ArrayList<>(List.of(
            new AddDefaultStampsMiddleware(), new AddBusNameStampMiddleware("default"), new RejectRedeliveredMessageMiddleware(),
            new DecodeFailedMessageMiddleware(ServiceLocator.of(serializers), failureTransports.values()), FlowContextMiddleware.withIdentityStamps(),
            new DispatchOnFailureMiddleware(lazy), new DispatchAfterCurrentBusMiddleware(sendersLocator, inbox),
            new FailedMessageProcessingMiddleware(failureTransports.values()), new DeduplicateMiddleware(locks)));
        middleware.addAll(customMiddleware);
        middleware.addAll(List.of(new SendMessageMiddleware(sendersLocator, events, true), inbox, new ChainMiddleware(lazy, sendersLocator),
            new HandleMessageMiddleware(new DefaultHandlersLocator(handlers), false, events)));

        Map<String, Sender> failureSenders = new HashMap<>();
        failureTransports.forEach((name, failure) -> failureSenders.put(name, transports.get(failure)));
        events.addSubscriber(new AddErrorDetailsStampListener());
        events.addSubscriber(new SendFailedMessageForRetryListener(sendersByName, ServiceLocator.of(retryStrategies), events));
        events.addSubscriber(new DispatchOnFailureListener(lazy));
        events.addSubscriber(new ReleaseDeduplicationLockOnFailureListener(locks));
        events.addSubscriber(new SendFailedMessageToFailureTransportListener(ServiceLocator.of(failureSenders), failureTransports));
        events.addSubscriber(new StopWorkerOnStopSignalListener());

        return bus = new DefaultMessageBus(middleware);
    }

    /** Handles the available messages of the transports, then returns. */
    public void consume(String... names) {
        consume(bus -> new SyncExecutionStrategy(bus), 1, names);
    }

    public void consume(Function<MessageBus, ExecutionStrategy> strategyFactory, int fetchSize, String... names) {
        ExecutionStrategy strategy = strategyFactory.apply(bus());
        Worker.Builder builder = Worker.builder(bus()).eventDispatcher(events).clock(clock).executionStrategy(strategy);
        for (String name : names) {
            builder.receiver(name, transports.get(name));
        }
        try {
            builder.build().run(WorkerOptions.DEFAULTS.withStopWhenEmpty(true).withFetchSize(fetchSize));
        } finally {
            strategy.shutdown();
        }
    }
}
