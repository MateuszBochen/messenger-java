/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.worker;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.MessageBus;
import io.github.mateuszbochen.messenger.cooldown.CooldownStatus;
import io.github.mateuszbochen.messenger.cooldown.CooldownStrategy;
import io.github.mateuszbochen.messenger.event.EventDispatcher;
import io.github.mateuszbochen.messenger.event.WorkerMessageFailedEvent;
import io.github.mateuszbochen.messenger.event.WorkerMessageHandledEvent;
import io.github.mateuszbochen.messenger.event.WorkerMessageReceivedEvent;
import io.github.mateuszbochen.messenger.event.WorkerRateLimitedEvent;
import io.github.mateuszbochen.messenger.event.WorkerRunningEvent;
import io.github.mateuszbochen.messenger.event.WorkerStartedEvent;
import io.github.mateuszbochen.messenger.event.WorkerStoppedEvent;
import io.github.mateuszbochen.messenger.event.WorkerTransportCoolingDownEvent;
import io.github.mateuszbochen.messenger.exception.DelayedMessageHandlingException;
import io.github.mateuszbochen.messenger.exception.EnvelopeAwareException;
import io.github.mateuszbochen.messenger.exception.HandlerFailedException;
import io.github.mateuszbochen.messenger.exception.MessengerException;
import io.github.mateuszbochen.messenger.exception.RejectRedeliveredMessageException;
import io.github.mateuszbochen.messenger.exception.TransportException;
import io.github.mateuszbochen.messenger.execution.Ack;
import io.github.mateuszbochen.messenger.execution.ExecutionCallback;
import io.github.mateuszbochen.messenger.execution.ExecutionStrategy;
import io.github.mateuszbochen.messenger.execution.SyncExecutionStrategy;
import io.github.mateuszbochen.messenger.handler.BatchHandler;
import io.github.mateuszbochen.messenger.ratelimiter.RateLimiter;
import io.github.mateuszbochen.messenger.stamp.AckStamp;
import io.github.mateuszbochen.messenger.stamp.BusNameStamp;
import io.github.mateuszbochen.messenger.stamp.ConsumedByWorkerStamp;
import io.github.mateuszbochen.messenger.stamp.FlushBatchHandlersStamp;
import io.github.mateuszbochen.messenger.stamp.HandledStamp;
import io.github.mateuszbochen.messenger.stamp.NoAutoAckStamp;
import io.github.mateuszbochen.messenger.stamp.ReceivedStamp;
import io.github.mateuszbochen.messenger.transport.CloseableTransport;
import io.github.mateuszbochen.messenger.transport.ConnectionKeepaliveReceiver;
import io.github.mateuszbochen.messenger.transport.KeepaliveReceiver;
import io.github.mateuszbochen.messenger.transport.QueueReceiver;
import io.github.mateuszbochen.messenger.transport.Receiver;
import io.github.mateuszbochen.messenger.transport.ReleasableReceiver;
import io.github.mateuszbochen.messenger.util.Throwables;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Receives messages from transports and dispatches them to a bus.
 *
 * <p>{@link #run} blocks its thread until the worker stops. Only {@link #stop()} and {@link #getMetadata()} can be called from other threads.
 * Interrupting the thread of the worker stops it too, once the current message is handled.
 */
public final class Worker {

    private enum Flush {
        /** Lets the batch handlers decide whether to flush. */
        IF_READY,
        /** Flushes the batches that wait for too long. */
        STALE,
        /** Flushes everything. */
        ALL
    }

    private record Fetched(Object receipt, Envelope envelope) {
    }

    private record InProgress(String transportName, Envelope envelope) {
    }

    private record PendingAck(String transportName, Ack ack, Object receipt, Thread source) {
    }

    /** A message held by a batch handler. */
    private record Deferred(String transportName, Envelope envelope, BooleanSupplier acknowledged, Object receipt, Instant queuedAt) {
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(Worker.class);
    private static final Duration STALE_BATCH_AGE = Duration.ofSeconds(30);

    private final Map<String, Receiver> receivers;
    private final MessageBus bus;
    private final EventDispatcher eventDispatcher;
    private final Map<String, RateLimiter> rateLimiters;
    private final Map<String, CooldownStrategy> cooldownStrategies;
    private final InstantSource clock;
    private final ExecutionStrategy executionStrategy;

    private final CountDownLatch stopSignal = new CountDownLatch(1);
    private volatile WorkerMetadata metadata;
    /** The messages being processed, by receipt. */
    private final Map<Object, InProgress> keepalives = new ConcurrentHashMap<>();
    /** The outcomes to tell to the transports. Guarded by itself, as batch handlers can tell them from any thread. */
    private final List<PendingAck> acks = new ArrayList<>();
    /** The last message held by each batch handler. */
    private Map<BatchHandler<?, ?>, Deferred> deferred = new IdentityHashMap<>();
    private final Map<String, CooldownStatus> coolingDownTransports = new LinkedHashMap<>();

    private Worker(Builder builder) {
        this.receivers = Collections.unmodifiableMap(new LinkedHashMap<>(builder.receivers));
        this.bus = builder.bus;
        this.eventDispatcher = builder.eventDispatcher;
        this.rateLimiters = Map.copyOf(builder.rateLimiters);
        this.cooldownStrategies = Map.copyOf(builder.cooldownStrategies);
        this.clock = builder.clock;
        this.executionStrategy = builder.executionStrategy == null ? new SyncExecutionStrategy(builder.bus) : builder.executionStrategy;
        this.metadata = new WorkerMetadata(List.copyOf(receivers.keySet()), List.of());
    }

    public static Builder builder(MessageBus bus) {
        return new Builder(bus);
    }

    public WorkerMetadata getMetadata() {
        return metadata;
    }

    /** Asks the worker to stop once the current messages are handled. A stopped worker cannot run again. */
    public void stop() {
        LOGGER.info("Stopping worker of {}.", metadata.transportNames());
        stopSignal.countDown();
    }

    /** Runs with the default options. */
    public void run() {
        run(WorkerOptions.DEFAULTS);
    }

    /** Receives the messages and dispatches them to the bus, until the worker is stopped. */
    public void run(WorkerOptions options) {
        metadata = new WorkerMetadata(metadata.transportNames(), options.queues());
        LOGGER.info("Starting worker of {}.", metadata.transportNames());
        Instant deadline = options.timeLimit() == null ? null : clock.instant().plus(options.timeLimit());
        eventDispatcher.dispatch(new WorkerStartedEvent(this, deadline, options.sleep()));
        if (!options.queues().isEmpty()) {
            receivers.forEach((transportName, receiver) -> {
                if (!(receiver instanceof QueueReceiver)) {
                    throw new MessengerException("Receiver for \"%s\" does not implement \"%s\".".formatted(transportName, QueueReceiver.class.getName()));
                }
            });
        }

        ScheduledExecutorService keepaliveThread = startKeepalive(options.keepalive());
        Map<String, Deque<Fetched>> waiting = new LinkedHashMap<>();
        boolean interrupted = false;
        try {
            try {
                consume(options, deadline, waiting);
            } catch (InterruptedException e) {
                // the flush below still settles the messages in flight, which needs a thread that can block
                interrupted = true;
                stop();
            } finally {
                // the rest of the batches is not handled when the worker stops or fails
                releaseWaitingMessages(waiting);
            }
            while (true) {
                try {
                    flush(Flush.ALL);
                    break;
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            eventDispatcher.dispatch(new WorkerStoppedEvent(this));
        } finally {
            if (keepaliveThread != null) {
                keepaliveThread.shutdownNow();
            }
            closeReceivers();
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void consume(WorkerOptions options, Instant deadline, Map<String, Deque<Fetched>> waiting) throws InterruptedException {
        Map<String, Iterator<Envelope>> buffered = new LinkedHashMap<>();

        polling:
        while (!isStopping()) {
            if (deadline != null && !clock.instant().isBefore(deadline)) {
                LOGGER.info("Worker stopped due to time limit of {} exceeded", options.timeLimit());
                break;
            }
            boolean handled = false;
            Instant startedAt = clock.instant();
            if (executionStrategy.shouldPauseConsumption() && executionStrategy.await(null)) {
                continue;
            }

            // drain buffered envelopes first: they are already off the broker and must not
            // be starved by fetching new messages from higher-priority receivers
            Set<String> transportNames = new LinkedHashSet<>(buffered.keySet());
            transportNames.addAll(receivers.keySet());
            for (String transportName : transportNames) {
                Receiver receiver = receivers.get(transportName);
                Iterator<Envelope> envelopes = buffered.remove(transportName);
                if (envelopes != null) {
                    // the buffer is drained: poll the receivers again, in their order of priority
                    if (!envelopes.hasNext()) {
                        continue polling;
                    }
                } else if (isCoolingDown(transportName)) {
                    continue;
                } else {
                    envelopes = prefetch(transportName, receiver, new FetchedMessages(transportName, receiver, options), waiting);
                }

                // lazy receivers fetch from the broker only when asked for the next message, once the worker is ready to handle it
                while (envelopes.hasNext()) {
                    Envelope envelope = envelopes.next();
                    handled = true;
                    Deque<Fetched> queue = waiting.getOrDefault(transportName, new ArrayDeque<>());
                    Object receipt = queue.isEmpty() ? new Object() : queue.getFirst().receipt();
                    if (receiver instanceof ConnectionKeepaliveReceiver) {
                        keepalives.put(receipt, new InProgress(transportName, envelope));
                    }
                    rateLimit(transportName);
                    // from here on, the message is not waiting anymore: it is not released when the worker stops or fails
                    queue.pollFirst();

                    handle(envelope, transportName, receipt, options.busName());
                    eventDispatcher.dispatch(new WorkerRunningEvent(this, false));

                    if (Thread.interrupted()) {
                        throw new InterruptedException();
                    }
                    if (executionStrategy.shouldPauseConsumption()) {
                        buffered.put(transportName, envelopes);
                        continue polling;
                    }
                    if (isStopping()) {
                        break polling;
                    }
                }

                // after handling a single receiver, quit and start the loop again
                // this should prevent multiple lower priority receivers from
                // blocking too long before the higher priority are checked
                if (handled) {
                    break;
                }
            }

            if (!handled && flush(Flush.IF_READY)) {
                continue;
            }
            if (flush(Flush.STALE) || handled) {
                continue;
            }
            if (options.stopWhenEmpty()) {
                // the messages in flight and the pending batches can dispatch new messages
                if (flush(Flush.ALL)) {
                    continue;
                }
                if (coolingDownTransports.isEmpty()) {
                    LOGGER.info("Worker stopped because no message was available");
                } else {
                    LOGGER.info("Worker stopped because no message was available outside of the transports that are cooling down: {}", coolingDownTransports.keySet());
                }
                break;
            }
            WorkerRunningEvent event = new WorkerRunningEvent(this, true);
            eventDispatcher.dispatch(event);
            if (!isStopping() && !event.shouldSkipSleep()) {
                sleep(options.sleep(), startedAt, deadline);
            }
        }
    }

    private void sleep(Duration duration, Instant startedAt, Instant deadline) throws InterruptedException {
        Instant wakeUpAt = startedAt.plus(duration);
        if (deadline != null && deadline.isBefore(wakeUpAt)) {
            wakeUpAt = deadline;
        }
        for (CooldownStatus status : coolingDownTransports.values()) {
            if (status.end() != null && status.end().isBefore(wakeUpAt)) {
                wakeUpAt = status.end();
            }
        }
        Duration remaining = Duration.between(clock.instant(), wakeUpAt);
        // messages in flight are acknowledged as soon as they are handled, instead of after the sleep
        if (remaining.isNegative() || remaining.isZero() || executionStrategy.await(remaining)) {
            return;
        }
        remaining = Duration.between(clock.instant(), wakeUpAt);
        if (!remaining.isNegative()) {
            stopSignal.await(remaining.toNanos(), TimeUnit.NANOSECONDS);
        }
    }

    private boolean isStopping() {
        return stopSignal.getCount() == 0;
    }

    private boolean isCoolingDown(String transportName) {
        CooldownStrategy strategy = cooldownStrategies.get(transportName);
        CooldownStatus status = strategy == null ? CooldownStatus.inactive() : strategy.checkStatus(transportName);
        if (!status.isCoolingDown()) {
            coolingDownTransports.remove(transportName);

            return false;
        }
        if (coolingDownTransports.put(transportName, status) == null) {
            eventDispatcher.dispatch(new WorkerTransportCoolingDownEvent(transportName, status));
        }

        return true;
    }

    /**
     * Reads the whole batch when the transport delivered it: the messages that wait for their turn are kept alive too, and the ones that still
     * wait when the worker stops are released.
     */
    private Iterator<Envelope> prefetch(String transportName, Receiver receiver, Iterator<Envelope> envelopes, Map<String, Deque<Fetched>> waiting) {
        boolean keepalive = receiver instanceof KeepaliveReceiver && !(receiver instanceof ConnectionKeepaliveReceiver);
        if (!keepalive && !(receiver instanceof ReleasableReceiver)) {
            return envelopes;
        }
        List<Envelope> batch = new ArrayList<>();
        Deque<Fetched> queue = waiting.computeIfAbsent(transportName, name -> new ArrayDeque<>());
        envelopes.forEachRemaining(envelope -> {
            Fetched fetched = new Fetched(new Object(), envelope);
            batch.add(envelope);
            queue.addLast(fetched);
            if (keepalive) {
                keepalives.put(fetched.receipt(), new InProgress(transportName, envelope));
            }
        });

        return batch.iterator();
    }

    private void handle(Envelope envelope, String transportName, Object receipt, String busName) {
        WorkerMessageReceivedEvent event = new WorkerMessageReceivedEvent(envelope, transportName);
        eventDispatcher.dispatch(event);
        envelope = event.getEnvelope();
        if (!event.shouldHandle()) {
            keepalives.remove(receipt);

            return;
        }
        if (busName != null) {
            envelope = envelope.withoutAll(BusNameStamp.class).with(new BusNameStamp(busName));
        }
        executionStrategy.execute(envelope.with(new ReceivedStamp(transportName), new ConsumedByWorkerStamp()), new ExecutionCallback() {
            @Override
            public void onHandled(Envelope handled, BooleanSupplier acknowledged, Throwable error) {
                List<NoAutoAckStamp> holders = handled.all(NoAutoAckStamp.class);
                if (holders.isEmpty() && !acknowledged.getAsBoolean()) {
                    addAck(transportName, new Ack(handled, error, null), receipt);
                }
                for (NoAutoAckStamp stamp : holders) {
                    deferred.put(stamp.handlerDescriptor().getBatchHandler(), new Deferred(transportName, handled, acknowledged, receipt, clock.instant()));
                }
                settle();
            }

            @Override
            public void onAcknowledged(Ack ack) {
                addAck(transportName, ack, receipt);
            }
        });
    }

    private void addAck(String transportName, Ack ack, Object receipt) {
        synchronized (acks) {
            acks.add(new PendingAck(transportName, ack, receipt, Thread.currentThread()));
        }
    }

    /** Tells the known outcomes to the transports. */
    private boolean settle() {
        List<PendingAck> settled;
        synchronized (acks) {
            settled = List.copyOf(acks);
            acks.clear();
        }
        for (PendingAck pending : settled) {
            Ack ack = pending.ack().combine();
            if (ack != null) {
                settle(pending.transportName(), ack.envelope(), ack.error(), pending.receipt());
            }
        }

        return !settled.isEmpty();
    }

    private void settle(String transportName, Envelope envelope, Throwable error, Object receipt) {
        Receiver receiver = receivers.get(transportName);
        CooldownStrategy cooldownStrategy = cooldownStrategies.get(transportName);
        if (error == null) {
            WorkerMessageHandledEvent event = new WorkerMessageHandledEvent(envelope, transportName);
            eventDispatcher.dispatch(event);
            envelope = event.getEnvelope();
            LOGGER.info("{} was handled successfully (acknowledging to transport).", envelope.getMessage().getClass().getName());
            keepalives.remove(receipt);
            receiver.ack(envelope);
            if (cooldownStrategy != null) {
                cooldownStrategy.recordSuccess(transportName, envelope);
            }

            return;
        }

        boolean rejectFirst = error instanceof RejectRedeliveredMessageException;
        if (rejectFirst) {
            // redelivered messages are rejected first so that continuous failures in an event listener or while
            // publishing for retry does not cause infinite redelivery loops
            keepalives.remove(receipt);
            receiver.reject(envelope);
        }
        if (error instanceof EnvelopeAwareException aware && aware.getEnvelope() != null) {
            envelope = aware.getEnvelope();
        }
        if (error instanceof DelayedMessageHandlingException) {
            // a retry must run the handlers again, so that they dispatch the delayed messages that failed again
            envelope = envelope.withoutAll(HandledStamp.class);
        }
        WorkerMessageFailedEvent event = new WorkerMessageFailedEvent(envelope, transportName, error);
        eventDispatcher.dispatch(event);
        envelope = event.getEnvelope();
        if (!rejectFirst) {
            keepalives.remove(receipt);
            if (event.willRetry()) {
                receiver.ack(envelope);
            } else {
                receiver.reject(envelope);
            }
        }
        // the strategy gets the envelope stamped by the listeners of the failed event, the retry listener included
        if (cooldownStrategy != null) {
            cooldownStrategy.recordFailure(transportName, envelope, error);
        }
    }

    private void rateLimit(String transportName) throws InterruptedException {
        RateLimiter rateLimiter = rateLimiters.get(transportName);
        if (rateLimiter == null || rateLimiter.tryAcquire()) {
            return;
        }
        LOGGER.info("Transport {} is being rate limited, waiting for token to become available...", transportName);
        eventDispatcher.dispatch(new WorkerRateLimitedEvent(rateLimiter, transportName));
        rateLimiter.acquire();
    }

    private boolean flush(Flush mode) throws InterruptedException {
        boolean flushed = executionStrategy.flush(mode == Flush.ALL);
        if (deferred.isEmpty()) {
            // a batch handler can tell the last outcomes from a thread of its own
            return settle() || flushed;
        }

        Map<BatchHandler<?, ?>, Deferred> flushable = new IdentityHashMap<>(deferred);
        if (mode == Flush.STALE) {
            Instant limit = clock.instant().minus(STALE_BATCH_AGE);
            flushable.values().removeIf(message -> message.queuedAt().isAfter(limit));
        }
        if (flushable.isEmpty()) {
            return flushed;
        }
        deferred.keySet().removeAll(flushable.keySet());
        flushable.forEach((handler, message) -> {
            if (!message.acknowledged().getAsBoolean()) {
                flush(handler, message, mode != Flush.IF_READY);
            }
        });

        return settle() || flushed;
    }

    private void flush(BatchHandler<?, ?> handler, Deferred message, boolean force) {
        Envelope envelope = message.envelope();
        Set<PendingAck> before = Collections.newSetFromMap(new IdentityHashMap<>());
        synchronized (acks) {
            before.addAll(acks);
        }
        try {
            bus.dispatch(envelope.withoutAll(AckStamp.class).with(new FlushBatchHandlersStamp(force)));
        } catch (Throwable e) {
            Throwables.rethrowIfFatal(e);
            failAcksOfDispatch(before);
            if (message.acknowledged().getAsBoolean()) {
                return;
            }
            Throwable error = e;
            envelope = envelope.withoutAll(NoAutoAckStamp.class);
            if (e instanceof HandlerFailedException failure) {
                // a retry must run the batch handlers whose flush failed
                Set<String> failed = failure.getWrappedExceptions().keySet();
                List<HandledStamp> succeeded = envelope.all(HandledStamp.class).stream().filter(stamp -> !failed.contains(stamp.handlerName())).toList();
                envelope = envelope.withoutAll(HandledStamp.class).with(succeeded);
                error = new HandlerFailedException(envelope, failure.getWrappedExceptions());
            }
            // the outcomes that the batch told during the flush come first, and this failure is ignored when they already gave the message its outcome
            envelope.last(AckStamp.class).ack(envelope, error);

            return;
        }
        if (!message.acknowledged().getAsBoolean()) {
            deferred.putIfAbsent(handler, new Deferred(message.transportName(), envelope, message.acknowledged(), message.receipt(), clock.instant()));
        }
    }

    /** Turns the outcomes that messages got during a failed dispatch into failures. */
    private void failAcksOfDispatch(Set<PendingAck> before) {
        synchronized (acks) {
            acks.replaceAll(pending -> before.contains(pending) || pending.source() != Thread.currentThread() ? pending
                : new PendingAck(pending.transportName(), pending.ack().failBecauseOfFlushingDispatch(), pending.receipt(), pending.source()));
        }
    }

    private ScheduledExecutorService startKeepalive(Duration interval) {
        if (interval == null || interval.isZero() || receivers.values().stream().noneMatch(KeepaliveReceiver.class::isInstance)) {
            return null;
        }
        ScheduledExecutorService thread = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread keepalive = new Thread(task, "messenger-keepalive");
            keepalive.setDaemon(true);

            return keepalive;
        });
        thread.scheduleAtFixedRate(() -> keepalive(interval), interval.toMillis(), interval.toMillis(), TimeUnit.MILLISECONDS);

        return thread;
    }

    private void keepalive(Duration interval) {
        keepalives.forEach((receipt, message) -> {
            try {
                ((KeepaliveReceiver) receivers.get(message.transportName())).keepalive(message.envelope(), interval);
            } catch (Throwable e) {
                // a scheduled task that throws is not run again
                LOGGER.warn("Keepalive request to transport {} failed: {}", message.transportName(), e.getMessage(), e);
            }
        });
    }

    /** Stops keeping alive the fetched messages the worker did not start handling, and gives them back to the receivers that can make them available again. */
    private void releaseWaitingMessages(Map<String, Deque<Fetched>> waiting) {
        waiting.forEach((transportName, messages) -> {
            messages.forEach(message -> keepalives.remove(message.receipt()));
            if (!(receivers.get(transportName) instanceof ReleasableReceiver receiver)) {
                return;
            }
            try {
                messages.forEach(message -> receiver.release(message.envelope()));
            } catch (RuntimeException e) {
                // the messages that are left come back when the transport gives up on their delivery
                LOGGER.warn("Releasing the messages of the transport \"{}\" failed: {}", transportName, e.getMessage(), e);
            }
        });
    }

    private void closeReceivers() {
        receivers.forEach((transportName, receiver) -> {
            if (receiver instanceof CloseableTransport closeable) {
                try {
                    closeable.close();
                } catch (RuntimeException e) {
                    LOGGER.warn("Closing the transport \"{}\" failed: {}", transportName, e.getMessage(), e);
                }
            }
        });
    }

    /** The messages of a fetch, which end when fetching fails and the transport has a cooldown strategy. */
    private final class FetchedMessages implements Iterator<Envelope> {

        private final String transportName;
        private final Supplier<Iterable<Envelope>> source;
        private Iterator<Envelope> envelopes;
        private boolean failed;

        private FetchedMessages(String transportName, Receiver receiver, WorkerOptions options) {
            this.transportName = transportName;
            int fetchSize = Math.max(1, options.fetchSize());
            this.source = options.queues().isEmpty() ? () -> receiver.get(fetchSize) : () -> ((QueueReceiver) receiver).getFromQueues(options.queues(), fetchSize);
        }

        @Override
        public boolean hasNext() {
            if (failed) {
                return false;
            }
            try {
                if (envelopes == null) {
                    envelopes = source.get().iterator();
                }

                return envelopes.hasNext();
            } catch (TransportException e) {
                CooldownStrategy cooldownStrategy = cooldownStrategies.get(transportName);
                if (cooldownStrategy == null) {
                    throw e;
                }
                LOGGER.warn("Fetching messages from transport {} failed: {}", transportName, e.getMessage(), e);
                cooldownStrategy.recordFailure(transportName, null, e);
                failed = true;

                return false;
            }
        }

        @Override
        public Envelope next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }

            return envelopes.next();
        }
    }

    /** Configures a worker. */
    public static final class Builder {

        private final MessageBus bus;
        private final Map<String, Receiver> receivers = new LinkedHashMap<>();
        private final Map<String, RateLimiter> rateLimiters = new HashMap<>();
        private final Map<String, CooldownStrategy> cooldownStrategies = new HashMap<>();
        private EventDispatcher eventDispatcher = EventDispatcher.none();
        private InstantSource clock = InstantSource.system();
        private ExecutionStrategy executionStrategy;

        private Builder(MessageBus bus) {
            this.bus = Objects.requireNonNull(bus);
        }

        /** Adds a transport to consume. The ones added first have a higher priority. */
        public Builder receiver(String transportName, Receiver receiver) {
            receivers.put(transportName, receiver);

            return this;
        }

        public Builder rateLimiter(String transportName, RateLimiter rateLimiter) {
            rateLimiters.put(transportName, rateLimiter);

            return this;
        }

        public Builder cooldownStrategy(String transportName, CooldownStrategy cooldownStrategy) {
            cooldownStrategies.put(transportName, cooldownStrategy);

            return this;
        }

        public Builder eventDispatcher(EventDispatcher eventDispatcher) {
            this.eventDispatcher = eventDispatcher;

            return this;
        }

        public Builder clock(InstantSource clock) {
            this.clock = clock;

            return this;
        }

        /** Sets how messages are handled, in the thread of the worker by default. The caller shuts the strategy down once the worker stopped. */
        public Builder executionStrategy(ExecutionStrategy executionStrategy) {
            this.executionStrategy = executionStrategy;

            return this;
        }

        public Worker build() {
            return new Worker(this);
        }
    }
}
