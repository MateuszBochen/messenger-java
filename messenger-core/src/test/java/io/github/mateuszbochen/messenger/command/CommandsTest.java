/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.command;

import static org.junit.jupiter.api.Assertions.*;

import io.github.mateuszbochen.messenger.RoutableMessageBus;
import io.github.mateuszbochen.messenger.WorkerRestarter;
import io.github.mateuszbochen.messenger.failure.FailedMessageRepository;
import io.github.mateuszbochen.messenger.fixtures.DummyMessage;
import io.github.mateuszbochen.messenger.fixtures.FailureNotice;
import io.github.mateuszbochen.messenger.fixtures.RecordingHandler;
import io.github.mateuszbochen.messenger.fixtures.TestApp;
import io.github.mateuszbochen.messenger.handler.HandlerDescriptor;
import io.github.mateuszbochen.messenger.handler.HandlerOptions;
import io.github.mateuszbochen.messenger.listener.StopWorkerOnRestartSignalListener;
import io.github.mateuszbochen.messenger.retry.MultiplierRetryStrategy;
import io.github.mateuszbochen.messenger.stamp.SentToFailureTransportStamp;
import io.github.mateuszbochen.messenger.transport.Transport;
import io.github.mateuszbochen.messenger.transport.memory.InMemoryTransport;
import io.github.mateuszbochen.messenger.util.InMemoryKeyValueStore;
import io.github.mateuszbochen.messenger.util.ServiceLocator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.StringReader;
import java.util.List;
import java.util.Map;

@Timeout(30)
class CommandsTest {

    private final TestApp app = new TestApp().route(DummyMessage.class, "async").route(FailureNotice.class, "async");
    private final InMemoryTransport async = app.transport("async");
    private final InMemoryTransport failed = app.transport("failed");
    private final RecordingHandler handler = new RecordingHandler(2, () -> new IllegalStateException("no luck"));
    private final InMemoryKeyValueStore store = new InMemoryKeyValueStore();
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    CommandsTest() {
        app.failureTransports.put("async", "failed");
        app.handle(DummyMessage.class, "h", handler).handle(FailureNotice.class, "n", message -> null);
    }

    private int run(String input, String... args) {
        out.reset();
        err.reset();
        ServiceLocator<Transport> transports = ServiceLocator.of(app.transports);
        FailedMessageRepository repository = new FailedMessageRepository(ServiceLocator.of(Map.of("failed", failed)), "failed", app.bus());
        RoutableMessageBus bus = new RoutableMessageBus(ServiceLocator.of(Map.of("default", app.bus())), app.bus());

        return new MessengerConsole(List.of(
            new ConsumeCommand(bus, transports, app.events, ServiceLocator.empty(), ServiceLocator.empty()),
            new FailedMessagesShowCommand(repository), new FailedMessagesRemoveCommand(repository), new FailedMessagesRetryCommand(repository, bus, app.events),
            new ShowMessagesCommand(transports), new StatsCommand(transports), new SetupTransportsCommand(transports, ServiceLocator.empty()),
            new StopWorkersCommand(new WorkerRestarter(store)), new DebugCommand(Map.of("default", app.handlers))),
            new CommandIo(new BufferedReader(new StringReader(input)), new PrintStream(out, true), new PrintStream(err, true))).run(args);
    }

    private void failTwoMessages() {
        app.bus().dispatch(new DummyMessage("1"));
        app.bus().dispatch(new DummyMessage("2"));
        assertEquals(0, run("", "messenger:consume", "async", "--stop-when-empty"));
        assertEquals(2, failed.getMessageCount());
    }

    @Test
    void consumesWithLimits() {
        for (int i = 0; i < 5; i++) {
            app.bus().dispatch(new FailureNotice("" + i));
        }

        assertEquals(0, run("", "messenger:consume", "as.*", "--limit=2"));
        assertEquals(3, async.getMessageCount());
        assertEquals(0, run("", "messenger:consume", "--all", "--exclude-receivers", "failed", "-l", "1", "--concurrency=2"));
        assertEquals(2, async.getMessageCount());
        assertEquals(0, run("", "messenger:consume", "async", "--time-limit=0.05", "--sleep=0.01"));
        assertEquals(0, async.getMessageCount());

        assertEquals(1, run("", "messenger:consume", "nope"));
        assertTrue(err.toString().contains("The receiver \"nope\" does not exist. Valid receivers are: async, failed."), err::toString);
        assertEquals(1, run("", "messenger:consume", "async", "--limit=0"));
        assertEquals(1, run("", "messenger:consume", "async", "--unknown"));
        assertEquals(1, run("", "messenger:consume"));
    }

    @Test
    void showsFailedMessages() {
        failTwoMessages();

        run("", "messenger:failed:show");
        assertTrue(out.toString().contains("no luck"));
        assertTrue(err.toString().contains("There are 2 messages pending"));
        run("", "messenger:failed:show", "--stats");
        assertTrue(out.toString().contains(DummyMessage.class.getName() + "  2"), out::toString);
        run("", "messenger:failed:show", "1", "-v");
        assertTrue(out.toString().contains("\"message\" : \"1\""), out::toString);
        assertTrue(out.toString().contains("java.lang.IllegalStateException: no luck at"), out::toString);
        run("", "messenger:failed:show", "--failed-before=1h");
        assertTrue(out.toString().contains("No failed messages were found."));
        run("", "messenger:failed:show", "--failed-after=1h", "--class-filter=" + DummyMessage.class.getName());
        assertTrue(out.toString().contains("no luck"));
        assertEquals(1, run("", "messenger:failed:show", "--failed-after=yesterday"));
        assertEquals(1, run("", "messenger:failed:show", "99"));
    }

    @Test
    void removesFailedMessages() {
        failTwoMessages();

        assertEquals(0, run("no\n", "messenger:failed:remove", "1"));
        assertEquals(2, failed.getMessageCount());
        assertEquals(1, run("", "messenger:failed:remove", "1", "--no-interaction"));
        assertEquals(0, run("yes\n", "messenger:failed:remove", "1"));
        assertEquals(1, failed.getMessageCount());
        assertEquals(1, run("", "messenger:failed:remove"));
        assertEquals(0, run("", "messenger:failed:remove", "--all", "--force"));
        assertEquals(0, failed.getMessageCount());
    }

    @Test
    void retriesFailedMessages() {
        failTwoMessages();

        assertEquals(0, run("skip\nretry\n", "messenger:failed:retry"));
        assertEquals(3, handler.handled.size());
        assertEquals(1, failed.getMessageCount());
        assertEquals("async", failed.all(null).get(0).last(SentToFailureTransportStamp.class).originalReceiverName());

        assertEquals(0, run("", "messenger:failed:retry", "--redispatch", "--force", "--failed-after=1h"), err::toString);
        assertEquals(0, failed.getMessageCount());
        assertEquals(1, async.getMessageCount());
        run("", "messenger:consume", "async", "--stop-when-empty");
        assertEquals(4, handler.handled.size());
    }

    @Test
    void retryReportsAMessageThatFailsAgain() {
        app.retryStrategies.put("failed", new MultiplierRetryStrategy(1, 0, 1, 0, 0));
        app.handlers.get(DummyMessage.class.getName()).add(HandlerDescriptor.of("always", message -> {
            throw new IllegalStateException("always");
        }, HandlerOptions.DEFAULTS));
        failTwoMessages();

        assertEquals(1, run("", "messenger:failed:retry", "1", "--force"));
        assertEquals(2, failed.getMessageCount(), "it goes back to the failure transport");
    }

    @Test
    void showsPendingMessagesAndStats() {
        app.bus().dispatch(new DummyMessage("1"));

        run("", "messenger:show", "async");
        assertTrue(out.toString().contains(DummyMessage.class.getName()));
        run("", "messenger:show", "async", "1", "-v");
        assertTrue(out.toString().contains("\"message\" : \"1\""));
        run("", "messenger:stats", "--format=json");
        assertEquals("{\"transports\":{\"async\":{\"count\":1},\"failed\":{\"count\":0}}}", out.toString().replaceAll("\\s", ""));
        run("", "messenger:setup-transports");
        assertTrue(err.toString().contains("does not support setup"));
        run("", "debug:messenger");
        assertTrue(out.toString().contains("handled by h"));
        assertEquals(1, run("", "messenger:nope"));
        assertEquals(0, run("", "messenger:list"));
        assertEquals(0, run("", "messenger:consume", "--help"));
        assertTrue(out.toString().contains("-l, --limit=LIMIT"));
    }

    @Test
    void signalsWorkers() {
        assertEquals(0, run("", "messenger:stop-workers", "async"));
        assertNotNull(store.get(StopWorkerOnRestartSignalListener.key("async")));
        assertNull(store.get(StopWorkerOnRestartSignalListener.key(null)));
    }

    @Test
    void parsesSizes() {
        assertEquals(128L << 20, ConsumeCommand.parseMemory("128M"));
        assertEquals(1L << 30, ConsumeCommand.parseMemory("1gb"));
        assertEquals(1000, ConsumeCommand.parseMemory("1000"));
        assertThrows(CommandException.class, () -> ConsumeCommand.parseMemory("lots"));
    }
}
