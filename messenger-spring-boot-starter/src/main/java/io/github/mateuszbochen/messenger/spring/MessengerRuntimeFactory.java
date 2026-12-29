/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.spring;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mateuszbochen.messenger.DefaultMessageBus;
import io.github.mateuszbochen.messenger.MessageBus;
import io.github.mateuszbochen.messenger.RoutableMessageBus;
import io.github.mateuszbochen.messenger.WorkerRestarter;
import io.github.mateuszbochen.messenger.command.Command;
import io.github.mateuszbochen.messenger.command.ConsumeCommand;
import io.github.mateuszbochen.messenger.command.DebugCommand;
import io.github.mateuszbochen.messenger.command.FailedMessagesRemoveCommand;
import io.github.mateuszbochen.messenger.command.FailedMessagesRetryCommand;
import io.github.mateuszbochen.messenger.command.FailedMessagesShowCommand;
import io.github.mateuszbochen.messenger.command.SetupTransportsCommand;
import io.github.mateuszbochen.messenger.command.ShowMessagesCommand;
import io.github.mateuszbochen.messenger.command.StatsCommand;
import io.github.mateuszbochen.messenger.command.StopWorkersCommand;
import io.github.mateuszbochen.messenger.cooldown.CooldownStrategy;
import io.github.mateuszbochen.messenger.cooldown.MultiplierCooldownStrategy;
import io.github.mateuszbochen.messenger.event.EventSubscriber;
import io.github.mateuszbochen.messenger.event.SimpleEventDispatcher;
import io.github.mateuszbochen.messenger.exception.LogicException;
import io.github.mateuszbochen.messenger.failure.FailedMessageRepository;
import io.github.mateuszbochen.messenger.handler.DefaultHandlersLocator;
import io.github.mateuszbochen.messenger.inbox.Inbox;
import io.github.mateuszbochen.messenger.listener.AddErrorDetailsStampListener;
import io.github.mateuszbochen.messenger.listener.DispatchOnFailureListener;
import io.github.mateuszbochen.messenger.listener.ReleaseDeduplicationLockOnFailureListener;
import io.github.mateuszbochen.messenger.listener.SendFailedMessageForRetryListener;
import io.github.mateuszbochen.messenger.listener.SendFailedMessageToFailureTransportListener;
import io.github.mateuszbochen.messenger.listener.StopWorkerOnRestartSignalListener;
import io.github.mateuszbochen.messenger.listener.StopWorkerOnStopSignalListener;
import io.github.mateuszbochen.messenger.lock.LockStore;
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
import io.github.mateuszbochen.messenger.middleware.RejectRedeliveredMessageMiddleware;
import io.github.mateuszbochen.messenger.middleware.SendMessageMiddleware;
import io.github.mateuszbochen.messenger.ratelimiter.RateLimiter;
import io.github.mateuszbochen.messenger.ratelimiter.TokenBucketRateLimiter;
import io.github.mateuszbochen.messenger.retry.MultiplierRetryStrategy;
import io.github.mateuszbochen.messenger.retry.RetryStrategy;
import io.github.mateuszbochen.messenger.transport.DefaultSendersLocator;
import io.github.mateuszbochen.messenger.transport.DelegatingTransportFactory;
import io.github.mateuszbochen.messenger.transport.OutboxSender;
import io.github.mateuszbochen.messenger.transport.Sender;
import io.github.mateuszbochen.messenger.transport.SendersLocator;
import io.github.mateuszbochen.messenger.transport.Transport;
import io.github.mateuszbochen.messenger.transport.TransportFactory;
import io.github.mateuszbochen.messenger.transport.serialization.ClaimCheckSerializer;
import io.github.mateuszbochen.messenger.transport.serialization.IdentityStampHeaderMapper;
import io.github.mateuszbochen.messenger.transport.serialization.InteropSerializer;
import io.github.mateuszbochen.messenger.transport.serialization.JacksonMessageSerializer;
import io.github.mateuszbochen.messenger.transport.serialization.JsonMappers;
import io.github.mateuszbochen.messenger.transport.serialization.MessageSerializer;
import io.github.mateuszbochen.messenger.transport.serialization.MessageTypes;
import io.github.mateuszbochen.messenger.transport.serialization.SigningSerializer;
import io.github.mateuszbochen.messenger.transport.serialization.StampCodec;
import io.github.mateuszbochen.messenger.transport.serialization.StampHeaderMapper;
import io.github.mateuszbochen.messenger.transport.sync.SyncTransportFactory;
import io.github.mateuszbochen.messenger.util.KeyValueStore;
import io.github.mateuszbochen.messenger.util.ServiceLocator;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.util.ClassUtils;

import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.regex.Pattern;

/** Creates the buses and the transports from the properties and from the beans of the application. */
class MessengerRuntimeFactory {

    private static final Pattern PACKAGE_WILDCARD = Pattern.compile("(?:[\\w$]+\\.)+\\*");

    private final MessengerProperties properties;
    private final ConfigurableListableBeanFactory beanFactory;
    private final ApplicationEventPublisher eventPublisher;
    private final Map<String, MessengerProperties.Transport> transportProperties;
    private final Map<String, String> failureTransports = new LinkedHashMap<>();
    private final Set<String> failureTransportNames = new LinkedHashSet<>();
    private final SimpleEventDispatcher eventDispatcher = new SimpleEventDispatcher();

    MessengerRuntimeFactory(MessengerProperties properties, ConfigurableListableBeanFactory beanFactory, ApplicationEventPublisher eventPublisher) {
        this.properties = properties;
        this.beanFactory = beanFactory;
        this.eventPublisher = eventPublisher;
        this.transportProperties = expandOutboxes(properties.transports());
    }

    MessengerRuntime create() {
        validateTransports();
        HandlerRegistry handlers = HandlerRegistry.discover(beanFactory, properties.buses().keySet());
        handlers.validateTransports(transportProperties);
        Map<String, List<String>> routing = createRouting(handlers);

        // the transports and the buses need each other: the maps are filled before the first message
        Map<String, MessageBus> buses = new LinkedHashMap<>();
        Map<String, Transport> transports = new LinkedHashMap<>();
        Map<String, Sender> senders = new LinkedHashMap<>();
        Map<String, Sender> failureSenders = new LinkedHashMap<>();
        Map<String, RetryStrategy> retryStrategies = new LinkedHashMap<>();
        Map<String, Inbox> inboxes = new LinkedHashMap<>();
        MessageBus defaultBus = (message, stamps) -> buses.get(properties.defaultBus()).dispatch(message, stamps);
        RoutableMessageBus routableBus = new RoutableMessageBus(ServiceLocator.of(buses), defaultBus);

        Map<String, MessageSerializer> serializers = createSerializers(handlers, routing);
        List<TransportFactory> factories = new ArrayList<>(beanFactory.getBeanProvider(TransportFactory.class).orderedStream().toList());
        factories.add(new SyncTransportFactory(routableBus, ServiceLocator.of(retryStrategies), ServiceLocator.of(failureSenders), eventDispatcher));
        // the bridges on the classpath, such as messenger-amqp, come last so that a bean can replace them
        ServiceLoader.load(TransportFactory.class, beanFactory.getBeanClassLoader()).forEach(factories::add);
        TransportFactory factory = new DelegatingTransportFactory(factories);
        transportProperties.forEach((name, transport) -> {
            Map<String, Object> options = new LinkedHashMap<>(transport.options());
            options.put("transport_name", name);
            transports.put(name, factory.createTransport(transport.dsn(), options, serializers.get(name)));
            retryStrategies.put(name, createRetryStrategy(transport.retryStrategy()));
            if (transport.inbox() != null) {
                inboxes.put(name, bean(transport.inbox(), Inbox.class));
            }
        });
        transportProperties.forEach((name, transport) -> senders.put(name, transport.outbox() == null ? transports.get(name)
            : new OutboxSender(transports.get(name), transports.get(transport.outbox()), name, transport.outbox(), failureTransports.get(transport.outbox()), new StampCodec())));
        failureTransports.forEach((name, failureTransport) -> failureSenders.put(name, senders.get(failureTransport)));

        SendersLocator sendersLocator = new DefaultSendersLocator(routing, ServiceLocator.of(senders));
        LockStore lockStore = beanFactory.getBeanProvider(LockStore.class).getIfAvailable();
        properties.buses().forEach((name, bus) -> buses.put(name, new DefaultMessageBus(
            new MiddlewareFactory(beanFactory, name, bus).create(defaults -> {
                InboxMiddleware inbox = inboxes.isEmpty() ? null : new InboxMiddleware(ServiceLocator.of(inboxes), failureTransportNames);
                defaults.before(new AddDefaultStampsMiddleware());
                defaults.before(new AddBusNameStampMiddleware(name));
                if (properties.rejectRedeliveredMessages()) {
                    defaults.before(new RejectRedeliveredMessageMiddleware());
                }
                defaults.before(new DecodeFailedMessageMiddleware(ServiceLocator.of(serializers), failureTransportNames));
                defaults.before(properties.identityStamps() ? FlowContextMiddleware.withIdentityStamps() : new FlowContextMiddleware());
                defaults.before(new DispatchOnFailureMiddleware(routableBusOr(buses, name)));
                defaults.before(new DispatchAfterCurrentBusMiddleware(sendersLocator, inbox));
                defaults.before(new FailedMessageProcessingMiddleware(failureTransportNames));
                if (lockStore != null) {
                    defaults.before(new DeduplicateMiddleware(lockStore));
                }
                defaults.after(new SendMessageMiddleware(sendersLocator, eventDispatcher, bus.defaultMiddleware().allowNoSenders()));
                if (inbox != null) {
                    defaults.after(inbox);
                }
                defaults.after(new ChainMiddleware(routableBusOr(buses, name), sendersLocator));
                defaults.after(new HandleMessageMiddleware(new DefaultHandlersLocator(handlers.ofBus(name)), bus.defaultMiddleware().allowNoHandlers(), eventDispatcher));
            }), bus.messages(), bus.unwrapExceptions())));

        subscribeListeners(routableBus, senders, failureSenders, retryStrategies, lockStore);

        Map<String, Transport> receivers = new LinkedHashMap<>();
        for (String name : failureTransportNames) {
            receivers.put(name, transports.get(name));
        }
        FailedMessageRepository failedMessages = new FailedMessageRepository(ServiceLocator.of(receivers), properties.failureTransport(), routableBus);

        return new MessengerRuntime(ServiceLocator.of(buses), routableBus, transports, senders, eventDispatcher, failedMessages,
            () -> createCommands(handlers, routableBus, transports, inboxes, failedMessages));
    }

    /** Sends the messages derived from another one to the bus their stamp names, or else to the current bus. */
    private static MessageBus routableBusOr(Map<String, MessageBus> buses, String name) {
        return new RoutableMessageBus(ServiceLocator.of(buses), (message, stamps) -> buses.get(name).dispatch(message, stamps));
    }

    private void subscribeListeners(MessageBus routableBus, Map<String, Sender> senders, Map<String, Sender> failureSenders, Map<String, RetryStrategy> retryStrategies, LockStore lockStore) {
        eventDispatcher.addSubscriber(new AddErrorDetailsStampListener());
        eventDispatcher.addSubscriber(new SendFailedMessageForRetryListener(ServiceLocator.of(senders), ServiceLocator.of(retryStrategies), eventDispatcher));
        eventDispatcher.addSubscriber(new DispatchOnFailureListener(routableBus));
        if (lockStore != null) {
            eventDispatcher.addSubscriber(new ReleaseDeduplicationLockOnFailureListener(lockStore));
        }
        if (!failureTransports.isEmpty()) {
            eventDispatcher.addSubscriber(new SendFailedMessageToFailureTransportListener(ServiceLocator.of(failureSenders), failureTransports));
        }
        eventDispatcher.addSubscriber(new StopWorkerOnStopSignalListener());
        eventDispatcher.addSubscriber(new StopWorkerOnRestartSignalListener(bean(MessengerAutoConfiguration.SIGNAL_STORE_BEAN_NAME, KeyValueStore.class)));
        beanFactory.getBeanProvider(EventSubscriber.class).orderedStream().forEach(eventDispatcher::addSubscriber);
        // lets @EventListener methods receive the events
        eventDispatcher.addListener(Object.class, eventPublisher::publishEvent);
    }

    private List<Command> createCommands(HandlerRegistry handlers, RoutableMessageBus routableBus, Map<String, Transport> transports, Map<String, Inbox> inboxes, FailedMessageRepository failedMessages) {
        Map<String, Transport> receivers = new LinkedHashMap<>();
        Set<String> consumable = new LinkedHashSet<>();
        Map<String, RateLimiter> rateLimiters = new LinkedHashMap<>();
        Map<String, CooldownStrategy> cooldownStrategies = new LinkedHashMap<>();
        transportProperties.entrySet().stream().filter(entry -> !isSync(entry.getValue()))
            .sorted(Comparator.comparingInt(entry -> -entry.getValue().priority()))
            .forEach(entry -> {
                String name = entry.getKey();
                MessengerProperties.Transport transport = entry.getValue();
                receivers.put(name, transports.get(name));
                if (transport.consumable()) {
                    consumable.add(name);
                }
                if (transport.rateLimiter() != null) {
                    rateLimiters.put(name, createRateLimiter(name, transport.rateLimiter()));
                }
                if (transport.cooldownStrategy().enabled() || transport.cooldownStrategy().bean() != null) {
                    cooldownStrategies.put(name, createCooldownStrategy(transport.cooldownStrategy()));
                }
            });
        ServiceLocator<Transport> all = ServiceLocator.of(transports);
        List<Command> commands = new ArrayList<>(List.of(
            new ConsumeCommand(routableBus, ServiceLocator.of(receivers), consumable, eventDispatcher, ServiceLocator.of(rateLimiters), ServiceLocator.of(cooldownStrategies)),
            new SetupTransportsCommand(all, ServiceLocator.of(inboxes)), new ShowMessagesCommand(all), new StatsCommand(all),
            new StopWorkersCommand(beanFactory.getBean(WorkerRestarter.class)), new DebugCommand(handlers.byBus())));
        if (!failureTransportNames.isEmpty()) {
            commands.addAll(List.of(new FailedMessagesShowCommand(failedMessages), new FailedMessagesRetryCommand(failedMessages, routableBus, eventDispatcher), new FailedMessagesRemoveCommand(failedMessages)));
        }
        commands.addAll(beanFactory.getBeanProvider(Command.class).orderedStream().toList());

        return commands;
    }

    /** Creates the transports of the outboxes that are configured with a DSN. */
    private static Map<String, MessengerProperties.Transport> expandOutboxes(Map<String, MessengerProperties.Transport> configured) {
        Map<String, MessengerProperties.Transport> transports = new LinkedHashMap<>(configured);
        configured.forEach((name, transport) -> {
            String outbox = transport.outbox();
            if (outbox == null || configured.containsKey(outbox)) {
                return;
            }
            if (!outbox.contains(":")) {
                throw invalid("the outbox \"%s\" of the \"%s\" transport is neither a configured transport nor a DSN.", outbox, name);
            }
            String outboxName = name + ".outbox";
            if (configured.containsKey(outboxName)) {
                throw invalid("the outbox DSN of the \"%s\" transport cannot create the \"%s\" transport, which is configured already.", name, outboxName);
            }
            // the outbox signs, retries and sends failed messages like the transport it serves,
            // but it uses the default serializer, because the one of that transport could drop the stamps that the outbox needs
            transports.put(outboxName, new MessengerProperties.Transport(outbox, null, transport.sign(), null, null, transport.failureTransport(), null, null, transport.retryStrategy(),
                MessengerProperties.CooldownStrategy.disabled(), null, 0, true));
            transports.put(name, transport.withOutbox(outboxName));
        });

        return transports;
    }

    private void validateTransports() {
        if (properties.failureTransport() != null && !transportProperties.containsKey(properties.failureTransport())) {
            throw invalid("the failure transport \"%s\" is not a configured transport.", properties.failureTransport());
        }
        transportProperties.forEach((name, transport) -> {
            if (transport.dsn() == null || transport.dsn().isBlank()) {
                throw invalid("the \"%s\" transport has no \"dsn\".", name);
            }
            if (transport.failureTransport() != null && !transportProperties.containsKey(transport.failureTransport())) {
                throw invalid("the failure transport \"%s\" of the \"%s\" transport is not a configured transport.", transport.failureTransport(), name);
            }
            String failureTransport = transport.failureTransport() == null ? properties.failureTransport() : transport.failureTransport();
            if (failureTransport != null) {
                failureTransports.put(name, failureTransport);
                failureTransportNames.add(failureTransport);
                if (transport.sign() && !transportProperties.get(failureTransport).sign()) {
                    throw invalid("the \"%s\" transport signs every message, so its failure transport \"%s\" must sign every message too.", name, failureTransport);
                }
            }
            if (name.equals(transport.outbox())) {
                throw invalid("the \"%s\" transport cannot be its own outbox.", name);
            }
            if (transport.outbox() != null && transport.sign() && !transportProperties.get(transport.outbox()).sign()) {
                throw invalid("the \"%s\" transport signs every message, so its outbox \"%s\" must sign every message too.", name, transport.outbox());
            }
            if (transport.sign() && properties.serializer().signingSecret().isEmpty()) {
                throw invalid("the \"%s\" transport signs its messages, set \"messenger.serializer.signing-secret\".", name);
            }
            if (transport.inbox() != null && !properties.identityStamps()) {
                throw invalid("the inbox of the \"%s\" transport records messages by id, enable \"messenger.identity-stamps\".", name);
            }
        });
    }

    private Map<String, List<String>> createRouting(HandlerRegistry handlers) {
        Map<String, List<String>> routing = new LinkedHashMap<>();
        properties.routing().forEach((type, names) -> {
            if (!type.equals("*") && !PACKAGE_WILDCARD.matcher(type).matches() && !ClassUtils.isPresent(type, beanFactory.getBeanClassLoader())) {
                throw invalid("\"messenger.routing\" contains \"%s\", which is not a class, a package wildcard nor \"*\". Write class names between brackets: messenger.routing[com.acme.Message].", type);
            }
            for (String name : names) {
                if (!transportProperties.containsKey(name)) {
                    throw invalid("\"%s\" is routed to \"%s\", which is not a configured transport.", type, name);
                }
            }
            routing.put(type, List.copyOf(names));
        });
        // a handler that names its transport adds it to the routing its message has already
        handlers.transports().forEach((type, names) -> {
            Set<String> all = new LinkedHashSet<>(DefaultSendersLocator.getSenderAliases(type, routing));
            all.addAll(names);
            routing.put(type.getName(), List.copyOf(all));
        });

        return routing;
    }

    private Map<String, MessageSerializer> createSerializers(HandlerRegistry handlers, Map<String, List<String>> routing) {
        if (transportProperties.isEmpty()) {
            return Map.of();
        }
        MessageTypes types = new MessageTypesFactory(beanFactory, properties.serializer().allowedPackages()).create(handlers.messageTypes(), routing.keySet());
        ObjectMapper mapper = beanFactory.containsBean("messengerObjectMapper") ? bean("messengerObjectMapper", ObjectMapper.class) : JsonMappers.create();
        MessageSerializer json = new JacksonMessageSerializer(types, mapper);

        Map<String, MessageSerializer> serializers = new LinkedHashMap<>();
        transportProperties.forEach((name, transport) -> {
            String serializerName = transport.serializer() == null ? properties.serializer().defaultSerializer() : transport.serializer();
            MessageSerializer serializer = switch (serializerName) {
                case "json" -> json;
                case "interop" -> {
                    List<StampHeaderMapper> mappers = new ArrayList<>(beanFactory.getBeanProvider(StampHeaderMapper.class).orderedStream().toList());
                    mappers.add(new IdentityStampHeaderMapper());
                    yield new InteropSerializer(json, null, mappers);
                }
                default -> bean(serializerName, MessageSerializer.class);
            };
            if (transport.sign()) {
                // only a failure transport receives messages that their first transport could not verify
                serializer = new SigningSerializer(serializer, properties.serializer().signingSecret(), "sha256", failureTransportNames.contains(name));
            }
            if (transport.claimCheck() != null) {
                // wraps the signing serializer, so that the signature covers the claimed message and not only its reference
                serializer = new ClaimCheckSerializer(serializer, bean(transport.claimCheck().store(), KeyValueStore.class), transport.claimCheck().maxSize());
            }
            serializers.put(name, serializer);
        });

        return serializers;
    }

    private RetryStrategy createRetryStrategy(MessengerProperties.RetryStrategy strategy) {
        return strategy.bean() != null ? bean(strategy.bean(), RetryStrategy.class)
            : new MultiplierRetryStrategy(strategy.maxRetries(), strategy.delay().toMillis(), strategy.multiplier(), strategy.maxDelay().toMillis(), strategy.jitter());
    }

    private CooldownStrategy createCooldownStrategy(MessengerProperties.CooldownStrategy strategy) {
        return strategy.bean() != null ? bean(strategy.bean(), CooldownStrategy.class)
            : new MultiplierCooldownStrategy(strategy.failureThreshold(), strategy.delay().toMillis(), strategy.multiplier(), strategy.maxDelay().toMillis(), strategy.jitter(), InstantSource.system());
    }

    private RateLimiter createRateLimiter(String name, MessengerProperties.RateLimiter limiter) {
        if (limiter.bean() != null) {
            return bean(limiter.bean(), RateLimiter.class);
        }
        if (limiter.limit() < 1) {
            throw invalid("the rate limiter of the \"%s\" transport needs a positive \"limit\", or a \"bean\".", name);
        }

        return new TokenBucketRateLimiter(limiter.limit(), limiter.interval());
    }

    private <T> T bean(String name, Class<T> type) {
        if (!beanFactory.containsBean(name)) {
            throw invalid("there is no \"%s\" bean, which must be a %s.", name, type.getSimpleName());
        }

        return beanFactory.getBean(name, type);
    }

    private static boolean isSync(MessengerProperties.Transport transport) {
        return transport.dsn().startsWith("sync://");
    }

    private static LogicException invalid(String message, Object... arguments) {
        return new LogicException("Invalid Messenger configuration: " + message.formatted(arguments));
    }
}
