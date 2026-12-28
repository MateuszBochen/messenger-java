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

import io.github.mateuszbochen.messenger.MessageBus;
import io.github.mateuszbochen.messenger.RoutableMessageBus;
import io.github.mateuszbochen.messenger.cooldown.CooldownStrategy;
import io.github.mateuszbochen.messenger.event.EventDispatcher;
import io.github.mateuszbochen.messenger.event.SimpleEventDispatcher;
import io.github.mateuszbochen.messenger.execution.ConcurrentExecutionStrategy;
import io.github.mateuszbochen.messenger.execution.ExecutionStrategy;
import io.github.mateuszbochen.messenger.execution.SyncExecutionStrategy;
import io.github.mateuszbochen.messenger.listener.StopWorkerOnFailureLimitListener;
import io.github.mateuszbochen.messenger.listener.StopWorkerOnMemoryLimitListener;
import io.github.mateuszbochen.messenger.listener.StopWorkerOnMessageLimitListener;
import io.github.mateuszbochen.messenger.ratelimiter.RateLimiter;
import io.github.mateuszbochen.messenger.transport.Receiver;
import io.github.mateuszbochen.messenger.transport.sync.SyncTransport;
import io.github.mateuszbochen.messenger.util.ServiceLocator;
import io.github.mateuszbochen.messenger.worker.Worker;
import io.github.mateuszbochen.messenger.worker.WorkerOptions;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Runs a worker in the thread of the command. */
public final class ConsumeCommand implements Command {

    private static final Duration DEFAULT_KEEPALIVE = Duration.ofSeconds(5);
    private static final Pattern MEMORY = Pattern.compile("(\\d+)\\s*([kmgt]?)b?", Pattern.CASE_INSENSITIVE);

    private final RoutableMessageBus bus;
    private final ServiceLocator<? extends Receiver> receivers;
    private final Set<String> defaultReceivers;
    private final EventDispatcher eventDispatcher;
    private final ServiceLocator<? extends RateLimiter> rateLimiters;
    private final ServiceLocator<? extends CooldownStrategy> cooldownStrategies;
    private volatile Worker worker;
    private volatile boolean stopped;

    /** The receivers, the rate limiters and the cooldown strategies are keyed by transport name. */
    public ConsumeCommand(RoutableMessageBus bus, ServiceLocator<? extends Receiver> receivers, EventDispatcher eventDispatcher,
                          ServiceLocator<? extends RateLimiter> rateLimiters, ServiceLocator<? extends CooldownStrategy> cooldownStrategies) {
        this(bus, receivers, null, eventDispatcher, rateLimiters, cooldownStrategies);
    }

    /** @param defaultReceivers names of the receivers to consume when none is named, or null for all */
    public ConsumeCommand(RoutableMessageBus bus, ServiceLocator<? extends Receiver> receivers, Collection<String> defaultReceivers, EventDispatcher eventDispatcher,
                          ServiceLocator<? extends RateLimiter> rateLimiters, ServiceLocator<? extends CooldownStrategy> cooldownStrategies) {
        this.bus = bus;
        this.receivers = receivers;
        this.defaultReceivers = defaultReceivers == null ? null : Set.copyOf(defaultReceivers);
        this.eventDispatcher = eventDispatcher;
        this.rateLimiters = rateLimiters;
        this.cooldownStrategies = cooldownStrategies;
    }

    @Override
    public CommandDefinition getDefinition() {
        return CommandDefinition.of("messenger:consume", "Consume messages", "[<transports or regular expressions, in order of priority>...]")
            .option("limit", "l", "LIMIT", "Limit the number of received messages")
            .option("failure-limit", "f", "LIMIT", "The number of failed messages the worker can consume")
            .option("memory-limit", "m", "SIZE", "The heap size that must survive garbage collection to stop the worker, like 512M")
            .option("time-limit", "t", "SECONDS", "The time limit the worker can handle new messages")
            .option("stop-when-empty", null, null, "Stop the worker once the transports have no message left instead of waiting for new ones")
            .option("sleep", null, "SECONDS", "Time to sleep before asking for new messages after no messages were found (default: 1)")
            .option("bus", "b", "NAME", "Name of the bus to which received messages should be dispatched (by default, bus is determined automatically)")
            .option("queues", null, "NAME", "Limit receivers to only consume from the specified queues (can be repeated)")
            .option("all", null, null, "Consume messages from all transports")
            .option("exclude-receivers", null, "NAME", "Exclude a transport from --all (can be repeated)")
            .option("keepalive", null, "SECONDS", "How often to use the keepalive mechanism of the transports that have one, 0 to disable it (default: 5)")
            .option("concurrency", null, "NUMBER", "The number of concurrent messages to process (default: 1)")
            .option("fetch-size", null, "NUMBER", "The number of messages to fetch per call to the transport (defaults to --concurrency)");
    }

    @Override
    public int run(CommandInput input, CommandIo io) {
        if (input.has("exclude-receivers") && !input.has("all")) {
            throw new CommandException("The \"--exclude-receivers\" option can only be used with the \"--all\" option.");
        }
        List<String> names = getReceiverNames(input);
        List<String> stopsWhen = new ArrayList<>();
        SimpleEventDispatcher dispatcher = createEventDispatcher(input, stopsWhen);

        Integer concurrencyOption = input.getPositiveInt("concurrency");
        int concurrency = concurrencyOption == null ? 1 : concurrencyOption;
        Integer fetchSize = input.getPositiveInt("fetch-size");
        Duration timeLimit = input.getSeconds("time-limit");
        if (timeLimit != null) {
            stopsWhen.add("been running for " + input.get("time-limit") + "s");
        }
        if (input.has("stop-when-empty")) {
            stopsWhen.add("found no message left in the transports");
        }
        stopsWhen.add("received a stop signal via the messenger:stop-workers command");

        WorkerOptions options = WorkerOptions.DEFAULTS
            .withSleep(Objects.requireNonNullElse(input.getSeconds("sleep"), WorkerOptions.DEFAULTS.sleep()))
            .withTimeLimit(timeLimit)
            .withStopWhenEmpty(input.has("stop-when-empty"))
            .withQueues(input.all("queues"))
            .withFetchSize(fetchSize == null ? concurrency : fetchSize)
            .withBusName(input.get("bus"))
            .withKeepalive(Objects.requireNonNullElse(input.getSeconds("keepalive"), DEFAULT_KEEPALIVE));

        MessageBus messageBus = input.has("bus") ? bus.getMessageBus(input.get("bus")) : bus;
        ExecutionStrategy strategy = concurrency == 1 ? new SyncExecutionStrategy(messageBus) : new ConcurrentExecutionStrategy(messageBus, concurrency);
        try {
            Worker.Builder builder = Worker.builder(messageBus).eventDispatcher(dispatcher).executionStrategy(strategy);
            for (String name : names) {
                Receiver receiver = receivers.get(name);
                if (receiver instanceof SyncTransport) {
                    continue;
                }
                builder.receiver(name, receiver);
                if (rateLimiters.has(name)) {
                    builder.rateLimiter(name, rateLimiters.get(name));
                }
                if (cooldownStrategies.has(name)) {
                    builder.cooldownStrategy(name, cooldownStrategies.get(name));
                }
            }
            Worker created = builder.build();
            if (created.getMetadata().transportNames().isEmpty()) {
                throw new CommandException("The sync transports handle their messages when they are dispatched: there is nothing to consume.");
            }
            io.note("Consuming messages from \"%s\".".formatted(String.join("\", \"", created.getMetadata().transportNames())));
            io.note("The worker will automatically exit once it has %s.".formatted(String.join(" or ", stopsWhen)));
            worker = created;
            // the command can be stopped before the worker is created
            if (stopped) {
                created.stop();
            }
            created.run(options);
        } finally {
            worker = null;
            strategy.shutdown();
        }

        return 0;
    }

    @Override
    public void stop() {
        stopped = true;
        Worker running = worker;
        if (running != null) {
            running.stop();
        }
    }

    private SimpleEventDispatcher createEventDispatcher(CommandInput input, List<String> stopsWhen) {
        SimpleEventDispatcher dispatcher = SimpleEventDispatcher.scopedFrom(eventDispatcher);
        Integer limit = input.getPositiveInt("limit");
        if (limit != null) {
            stopsWhen.add("processed " + limit + " messages");
            dispatcher.addSubscriber(new StopWorkerOnMessageLimitListener(limit));
        }
        Integer failureLimit = input.getPositiveInt("failure-limit");
        if (failureLimit != null) {
            stopsWhen.add("reached " + failureLimit + " failed messages");
            dispatcher.addSubscriber(new StopWorkerOnFailureLimitListener(failureLimit));
        }
        if (input.has("memory-limit")) {
            stopsWhen.add("exceeded " + input.get("memory-limit") + " of memory");
            dispatcher.addSubscriber(new StopWorkerOnMemoryLimitListener(parseMemory(input.get("memory-limit"))));
        }

        return dispatcher;
    }

    private List<String> getReceiverNames(CommandInput input) {
        List<String> available = List.copyOf(receivers.names());
        List<String> defaults = available.stream().filter(name -> defaultReceivers == null || defaultReceivers.contains(name)).toList();
        Set<String> names = new LinkedHashSet<>();
        if (input.has("all")) {
            names.addAll(defaults);
            input.all("exclude-receivers").forEach(names::remove);
        } else if (input.arguments().isEmpty() && defaults.size() == 1) {
            names.addAll(defaults);
        } else {
            for (String argument : input.arguments()) {
                Set<String> matching = new LinkedHashSet<>(available);
                matching.removeIf(name -> !matches(argument, name));
                if (matching.isEmpty()) {
                    throw new CommandException("The receiver \"%s\" does not exist. Valid receivers are: %s.".formatted(argument, String.join(", ", available)));
                }
                names.addAll(matching);
            }
        }
        if (names.isEmpty()) {
            throw new CommandException("Please pass at least one receiver. Valid receivers are: %s.".formatted(String.join(", ", available)));
        }

        return List.copyOf(names);
    }

    private static boolean matches(String argument, String name) {
        try {
            return argument.equals(name) || name.matches(argument);
        } catch (PatternSyntaxException e) {
            throw new CommandException("\"%s\" is neither a receiver nor a valid regular expression.".formatted(argument), e);
        }
    }

    static long parseMemory(String value) {
        Matcher matcher = MEMORY.matcher(value.trim());
        if (!matcher.matches()) {
            throw new CommandException("Option \"memory-limit\" must be a size like 512M, \"%s\" passed.".formatted(value));
        }

        return Long.parseLong(matcher.group(1)) << 10 * (" kmgt".indexOf((matcher.group(2) + " ").toLowerCase(Locale.ROOT).charAt(0)));
    }
}
