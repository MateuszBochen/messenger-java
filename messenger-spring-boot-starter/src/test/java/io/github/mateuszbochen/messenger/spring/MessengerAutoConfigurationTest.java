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

import static org.junit.jupiter.api.Assertions.*;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.MessageBus;
import io.github.mateuszbochen.messenger.annotation.AsMessageHandler;
import io.github.mateuszbochen.messenger.annotation.AsMessageMiddleware;
import io.github.mateuszbochen.messenger.command.CommandIo;
import io.github.mateuszbochen.messenger.event.WorkerMessageFailedEvent;
import io.github.mateuszbochen.messenger.exception.HandlerFailedException;
import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import io.github.mateuszbochen.messenger.exception.LogicException;
import io.github.mateuszbochen.messenger.exception.MessageDecodingFailedException;
import io.github.mateuszbochen.messenger.exception.NoHandlerForMessageException;
import io.github.mateuszbochen.messenger.exception.ValidationFailedException;
import io.github.mateuszbochen.messenger.failure.FailedMessageFilter;
import io.github.mateuszbochen.messenger.handler.MessageHandler;
import io.github.mateuszbochen.messenger.lock.InMemoryLockStore;
import io.github.mateuszbochen.messenger.middleware.AddDefaultStampsMiddleware;
import io.github.mateuszbochen.messenger.middleware.Middleware;
import io.github.mateuszbochen.messenger.middleware.MiddlewareStack;
import io.github.mateuszbochen.messenger.middleware.SendMessageMiddleware;
import io.github.mateuszbochen.messenger.spring.app.OrderPlaced;
import io.github.mateuszbochen.messenger.stamp.BusNameStamp;
import io.github.mateuszbochen.messenger.stamp.CausationStamp;
import io.github.mateuszbochen.messenger.stamp.DeduplicateStamp;
import io.github.mateuszbochen.messenger.stamp.ErrorDetailsStamp;
import io.github.mateuszbochen.messenger.stamp.HandledStamp;
import io.github.mateuszbochen.messenger.stamp.MessageIdStamp;
import io.github.mateuszbochen.messenger.transport.memory.InMemoryTransport;
import io.github.mateuszbochen.messenger.transport.serialization.MessageTypes;
import io.github.mateuszbochen.messenger.util.InMemoryKeyValueStore;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.validation.ValidationAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

class MessengerAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(MessengerAutoConfiguration.class, ValidationAutoConfiguration.class));

    record Ping(String text) {
    }

    record Pong(String text) {
    }

    record Validated(@NotBlank String name) {
    }

    interface Event {
    }

    record Created(int id) implements Event {
    }

    static class Log extends CopyOnWriteArrayList<String> {
    }

    @Configuration
    static class Handlers {
        @Bean
        Log log() {
            return new Log();
        }

        @Bean
        PingHandler pingHandler(MessageBus bus, Log log) {
            return new PingHandler(bus, log);
        }

        @Bean
        MessageHandler<Pong, Void> pongHandler(Log log) {
            return pong -> {
                log.add("pong " + pong.text());

                return null;
            };
        }
    }

    static class PingHandler {
        private final MessageBus bus;
        private final Log log;

        PingHandler(MessageBus bus, Log log) {
            this.bus = bus;
            this.log = log;
        }

        @AsMessageHandler
        void onPing(Ping ping) {
            log.add("ping " + ping.text());
            bus.dispatch(new Pong(ping.text()));
        }
    }

    private static String type(Class<?> type) {
        return type.getName();
    }

    private static void consume(ApplicationContext context, String... args) {
        String[] command = Stream.concat(Stream.of("messenger:consume", "--stop-when-empty"), Stream.of(args)).toArray(String[]::new);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        PrintStream stream = new PrintStream(output, true);
        assertEquals(0, context.getBean(Messenger.class).createConsole(new CommandIo(new BufferedReader(new StringReader("")), stream, stream)).run(command), output::toString);
    }

    private static InMemoryTransport transport(ApplicationContext context, String name) {
        return (InMemoryTransport) context.getBean(Messenger.class).getTransports().get(name);
    }

    private static String rootMessage(Throwable failure) {
        Throwable cause = failure;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }

        return cause.getMessage();
    }

    @Test
    void handlesMessagesWithoutConfiguration() {
        runner.withUserConfiguration(Handlers.class).run(context -> {
            context.getBean(MessageBus.class).dispatch(new Ping("a"));

            assertEquals(List.of("ping a", "pong a"), context.getBean(Log.class));
            assertThrows(NoHandlerForMessageException.class, () -> context.getBean(MessageBus.class).dispatch(new Created(1)));
        });
    }

    @Test
    void sendsRetriesAndConsumesMessages() {
        runner.withUserConfiguration(Handlers.class).withPropertyValues(
            "messenger.transports.async=in-memory://?serialize=true",
            "messenger.transports.failed.dsn=in-memory://",
            "messenger.failure-transport=failed",
            "messenger.identity-stamps=true",
            "messenger.routing[" + type(Ping.class) + "]=async",
            "messenger.routing[" + type(Pong.class) + "]=async").run(context -> {
                context.getBean(MessageBus.class).dispatch(new Ping("a"));
                assertTrue(context.getBean(Log.class).isEmpty());

                consume(context, "async");

                assertEquals(List.of("ping a", "pong a"), context.getBean(Log.class));
                List<Envelope> acknowledged = transport(context, "async").getAcknowledged();
                assertEquals(acknowledged.get(0).last(MessageIdStamp.class).id(), acknowledged.get(1).last(CausationStamp.class).id());
            });
    }

    static class FailingHandler implements MessageHandler<Created, Void> {
        @Override
        public Void handle(Created message) {
            throw new IllegalStateException("no");
        }
    }

    @Configuration
    static class FailingConfiguration {
        final List<Object> events = new ArrayList<>();

        @Bean
        FailingHandler failingHandler() {
            return new FailingHandler();
        }

        @EventListener
        void onFailure(WorkerMessageFailedEvent event) {
            events.add(event.willRetry());
        }
    }

    @Test
    void usesTheFailureTransportAndPublishesSpringEvents() {
        runner.withUserConfiguration(FailingConfiguration.class).withPropertyValues(
            "messenger.transports.async.dsn=in-memory://",
            "messenger.transports.async.failure-transport=failed",
            "messenger.transports.async.retry-strategy.max-retries=1",
            "messenger.transports.async.retry-strategy.delay=0",
            "messenger.transports.failed.dsn=in-memory://",
            // an interface routes the messages that implement it
            "messenger.routing[" + type(Event.class) + "]=async").run(context -> {
                context.getBean(MessageBus.class).dispatch(new Created(1));
                consume(context, "async");

                assertEquals(List.of(true, false), context.getBean(FailingConfiguration.class).events);
                assertEquals(1, transport(context, "failed").getMessageCount());
                assertEquals("no", context.getBean(Messenger.class).getFailedMessages().all("failed", FailedMessageFilter.NONE, null).get(0).last(ErrorDetailsStamp.class).exceptionMessage());
            });
    }

    static class TransportHandler {
        @AsMessageHandler(transport = "async")
        void on(Created message) {
        }
    }

    @Test
    void routesToTheTransportOfTheHandler() {
        runner.withBean(TransportHandler.class).withPropertyValues("messenger.transports.async=in-memory://").run(context -> {
            context.getBean(MessageBus.class).dispatch(new Created(1));
            assertEquals(1, transport(context, "async").getMessageCount());
        });
        runner.withBean(TransportHandler.class).run(context -> assertTrue(rootMessage(context.getStartupFailure()).contains("\"async\" is not a configured transport")));
    }

    @AsMessageMiddleware(before = SendMessageMiddleware.class)
    static class First extends Recording {
    }

    @AsMessageMiddleware(bus = "commands", before = AddDefaultStampsMiddleware.class)
    static class VeryFirst extends Recording {
    }

    static class Listed extends Recording {
    }

    abstract static class Recording implements Middleware {
        static final List<String> CALLS = new CopyOnWriteArrayList<>();

        @Override
        public Envelope handle(Envelope envelope, MiddlewareStack stack) {
            CALLS.add(getClass().getSimpleName() + (envelope.has(BusNameStamp.class) ? " " + envelope.last(BusNameStamp.class).busName() : ""));

            return stack.next().handle(envelope, stack);
        }
    }

    static class CommandHandler {
        @AsMessageHandler(bus = "commands")
        void on(Validated message) {
        }
    }

    static class TwoBuses {
        final MessageBus commands;
        final MessageBus defaultBus;

        TwoBuses(@Qualifier("commands") MessageBus commands, MessageBus defaultBus) {
            this.commands = commands;
            this.defaultBus = defaultBus;
        }
    }

    @Test
    void configuresSeveralBuses() {
        Recording.CALLS.clear();
        ApplicationContextRunner two = runner.withBean(First.class).withBean(VeryFirst.class).withBean("listed", Listed.class).withBean(CommandHandler.class).withBean(TwoBuses.class)
            .withPropertyValues("messenger.buses.commands.middleware=validation,listed", "messenger.buses.commands.unwrap-exceptions=true",
                "messenger.buses.events.default-middleware.allow-no-handlers=true", "messenger.buses.events.messages=" + type(Event.class));
        two.run(context -> assertTrue(rootMessage(context.getStartupFailure()).contains("messenger.default-bus")));
        two.withPropertyValues("messenger.default-bus=events").run(context -> {
            TwoBuses buses = context.getBean(TwoBuses.class);

            buses.commands.dispatch(new Validated("ok"));
            assertEquals(List.of("VeryFirst", "Listed commands", "First commands"), Recording.CALLS);
            assertThrows(ValidationFailedException.class, () -> buses.commands.dispatch(new Validated("")));

            buses.defaultBus.dispatch(new Created(1));
            assertEquals("First events", Recording.CALLS.get(Recording.CALLS.size() - 1));
            assertThrows(InvalidArgumentException.class, () -> buses.defaultBus.dispatch(new Validated("ok")));
        });
    }

    @Test
    void signsStoresAndForwardsMessages() {
        runner.withUserConfiguration(Handlers.class).withBean("claims", InMemoryKeyValueStore.class).withPropertyValues(
            "messenger.serializer.signing-secret=s3cret",
            "messenger.transports.async.dsn=in-memory://?serialize=true",
            "messenger.transports.async.sign=true",
            "messenger.transports.async.outbox=in-memory://?serialize=true",
            "messenger.transports.async.claim-check.store=claims",
            "messenger.transports.async.claim-check.max-size=1000",
            "messenger.routing[*]=async").run(context -> {
                context.getBean(MessageBus.class).dispatch(new Pong("a".repeat(2000)));

                assertEquals(1, transport(context, "async.outbox").getMessageCount());
                consume(context, "async.outbox");
                assertEquals(0, transport(context, "async.outbox").getMessageCount());
                assertEquals(1, transport(context, "async").getMessageCount());
                consume(context, "async");
                assertEquals(List.of("pong " + "a".repeat(2000)), context.getBean(Log.class));
            });
    }

    @Test
    void consumesTransportsByPriorityExceptTheOnesOfOthers() {
        runner.withUserConfiguration(Handlers.class).withPropertyValues(
            "messenger.transports.low=in-memory://", "messenger.transports.high.dsn=in-memory://", "messenger.transports.high.priority=5",
            "messenger.transports.other.dsn=in-memory://", "messenger.transports.other.consumable=false", "messenger.transports.now=sync://").run(context -> {
                for (String name : List.of("low", "high", "other")) {
                    transport(context, name).send(new Envelope(new Pong(name)));
                }

                consume(context, "--all");
                assertEquals(List.of("pong high", "pong low"), context.getBean(Log.class));
                consume(context, "other");
                assertEquals(3, context.getBean(Log.class).size());
            });
    }

    @Test
    void decodesOnlyTheTypesOfTheApplication() {
        runner.withUserConfiguration(Handlers.class).withPropertyValues("messenger.transports.async=in-memory://", "messenger.serializer.allowed-packages=" + OrderPlaced.class.getPackageName())
            .run(context -> {
                MessageTypes types = new MessageTypesFactory((ConfigurableListableBeanFactory) context.getAutowireCapableBeanFactory(), List.of(OrderPlaced.class.getPackageName()))
                    .create(Set.of(Ping.class, Event.class, Object.class, java.io.Serializable.class), Set.of("*"));

                assertEquals(OrderPlaced.class, types.classOf("order.placed"));
                assertEquals(Ping.class, types.classOf(type(Ping.class)));
                assertEquals(Created.class, types.classOf(type(Created.class)));
                for (Class<?> refused : List.of(Pong.class, HashMap.class, IllegalStateException.class, Messenger.class, LogicException.class)) {
                    assertThrows(MessageDecodingFailedException.class, () -> types.classOf(refused.getName()));
                }
            });
    }

    @Test
    void explainsConfigurationErrors() {
        Map<List<String>, String> errors = new LinkedHashMap<>();
        errors.put(List.of("messenger.routing[*]=nope"), "\"nope\", which is not a configured transport");
        errors.put(List.of("messenger.transports.a=in-memory://", "messenger.routing[com.acme.Missing]=a"), "not a class");
        errors.put(List.of("messenger.failure-transport=nope"), "failure transport \"nope\"");
        errors.put(List.of("messenger.transports.a.dsn=in-memory://", "messenger.transports.a.sign=true"), "signing-secret");
        errors.put(List.of("messenger.transports.a.dsn=in-memory://", "messenger.transports.a.outbox=a"), "its own outbox");
        errors.put(List.of("messenger.transports.a.dsn=in-memory://", "messenger.transports.a.outbox=b"), "neither a configured transport nor a DSN");
        errors.put(List.of("messenger.transports.a.dsn=in-memory://", "messenger.transports.a.inbox=b"), "identity-stamps");
        errors.put(List.of("messenger.transports.a.dsn=in-memory://", "messenger.transports.a.sign=true", "messenger.transports.f=in-memory://", "messenger.failure-transport=f",
            "messenger.serializer.signing-secret=s"), "\"f\" must sign");
        errors.put(List.of("messenger.transports.a.dsn=in-memory://", "messenger.transports.a.serializer=nope"), "no \"nope\" bean");
        errors.put(List.of("messenger.transports.a=amqp://"), "\"amqp\"");
        errors.put(List.of("messenger.buses.a.middleware=nope"), "middleware \"nope\"");
        errors.forEach((properties, message) -> runner.withPropertyValues(properties.toArray(String[]::new))
            .run(context -> {
                assertNotNull(context.getStartupFailure(), message);
                assertTrue(rootMessage(context.getStartupFailure()).contains(message), () -> rootMessage(context.getStartupFailure()));
            }));
    }

    static class RecordingTransactionManager extends AbstractPlatformTransactionManager {
        final List<String> calls = new ArrayList<>();

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            calls.add("begin");
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            calls.add("commit");
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            calls.add("rollback");
        }
    }

    @Test
    void handlesMessagesInATransaction() {
        runner.withUserConfiguration(Handlers.class, FailingConfiguration.class).withBean(RecordingTransactionManager.class)
            .withBean("succeeding", MessageHandler.class, () -> new SucceedingHandler())
            .withPropertyValues("messenger.buses.main.middleware=transaction").run(context -> {
                RecordingTransactionManager transactions = context.getBean(RecordingTransactionManager.class);

                context.getBean(MessageBus.class).dispatch(new Pong("a"));
                assertEquals(List.of("begin", "commit"), transactions.calls);
                HandlerFailedException e = assertThrows(HandlerFailedException.class, () -> context.getBean(MessageBus.class).dispatch(new Created(1)));
                assertEquals(List.of("begin", "commit", "begin", "rollback"), transactions.calls);
                assertFalse(e.getEnvelope().has(HandledStamp.class), "the work of the other handler is undone");
            });
    }

    static class SucceedingHandler implements MessageHandler<Created, Void> {
        @Override
        public Void handle(Created message) {
            return null;
        }
    }

    static class SharedHandler {
        final String name;
        final List<String> calls;

        SharedHandler(String name, List<String> calls) {
            this.name = name;
            this.calls = calls;
        }

        @AsMessageHandler
        void on(Ping ping) {
            calls.add(name);
        }
    }

    static class PrivateHandler {
        @AsMessageHandler
        private void on(Ping ping) {
        }
    }

    @Test
    void supportsSeveralBeansOfAClassAndProxies() {
        List<String> calls = new ArrayList<>();
        runner.withBean("a", SharedHandler.class, () -> new SharedHandler("a", calls))
            .withBean("b", SharedHandler.class, () -> (SharedHandler) proxy(new SharedHandler("b", calls))).run(context -> {
                Envelope envelope = context.getBean(MessageBus.class).dispatch(new Ping("x"));

                assertEquals(List.of("a", "b"), calls);
                assertEquals(List.of(type(SharedHandler.class) + "::on@a", type(SharedHandler.class) + "::on@b"), envelope.all(HandledStamp.class).stream().map(HandledStamp::handlerName).toList());
            });
        runner.withBean(PrivateHandler.class, () -> (PrivateHandler) proxy(new PrivateHandler()))
            .run(context -> assertTrue(rootMessage(context.getStartupFailure()).contains("cannot be called through the proxy")));
    }

    private static Object proxy(Object target) {
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);

        return factory.getProxy();
    }

    @Test
    void deduplicatesWhenALockStoreExists() {
        runner.withUserConfiguration(Handlers.class).withBean(InMemoryLockStore.class).withPropertyValues("messenger.transports.async=in-memory://", "messenger.routing[*]=async").run(context -> {
            context.getBean(MessageBus.class).dispatch(new Pong("a"), DeduplicateStamp.of("k"));
            context.getBean(MessageBus.class).dispatch(new Pong("b"), DeduplicateStamp.of("k"));

            assertEquals(1, transport(context, "async").getMessageCount());
        });
    }

    @Test
    void separatesTheCommandFromTheProperties() {
        assertArrayEquals(new String[] {"messenger:consume", "async", "--limit=2", "-vv"},
            MessengerArguments.extract("--spring.profiles.active=prod", "messenger:consume", "async", "--limit=2", "--logging.level.root=debug", "-vv"));
        assertEquals(0, MessengerArguments.extract("import", "messenger:consume").length);
    }
}
