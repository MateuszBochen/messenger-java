/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.execution;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.MessageBus;
import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import io.github.mateuszbochen.messenger.util.Throwables;

import java.time.Duration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/**
 * Handles several messages at the same time, on a pool of threads.
 *
 * <p>Handlers and middleware are shared by the threads, so they must be thread-safe. The messages can complete in another order than the one they
 * were received in. The events of the worker, the retries and the acknowledgements still happen in the thread of the worker.
 */
public final class ConcurrentExecutionStrategy implements ExecutionStrategy {

    private static final AtomicInteger POOLS = new AtomicInteger();

    private final MessageExecutor executor;
    private final int concurrency;
    private final ExecutorService threads;
    private final BlockingQueue<Runnable> completions = new LinkedBlockingQueue<>();
    private int inFlight;

    public ConcurrentExecutionStrategy(MessageBus bus, int concurrency) {
        if (concurrency < 1) {
            throw new InvalidArgumentException("The concurrency must be greater than zero.");
        }
        this.executor = new MessageExecutor(bus);
        this.concurrency = concurrency;
        String prefix = "messenger-" + POOLS.incrementAndGet() + "-";
        AtomicInteger number = new AtomicInteger();
        this.threads = Executors.newFixedThreadPool(concurrency, task -> new Thread(task, prefix + number.incrementAndGet()));
    }

    @Override
    public void execute(Envelope envelope, ExecutionCallback callback) {
        ++inFlight;
        threads.execute(() -> {
            try {
                executor.execute(envelope, new ExecutionCallback() {
                    @Override
                    public void onHandled(Envelope handled, BooleanSupplier acknowledged, Throwable error) {
                        completions.add(() -> callback.onHandled(handled, acknowledged, error));
                    }

                    @Override
                    public void onAcknowledged(Ack ack) {
                        callback.onAcknowledged(ack);
                    }
                });
            } catch (Throwable e) {
                // only fatal errors get here: they must stop the worker
                completions.add(() -> {
                    throw Throwables.sneakyThrow(e);
                });
            }
            // a handler that was interrupted must not stop the next message of this thread
            Thread.interrupted();
        });
        drain();
    }

    @Override
    public boolean shouldPauseConsumption() {
        return inFlight >= concurrency;
    }

    @Override
    public boolean await(Duration timeout) throws InterruptedException {
        if (inFlight == 0) {
            return false;
        }
        Runnable completion = timeout == null ? completions.take() : completions.poll(timeout.toNanos(), TimeUnit.NANOSECONDS);
        if (completion == null) {
            return false;
        }
        complete(completion);

        return true;
    }

    @Override
    public boolean flush(boolean force) throws InterruptedException {
        boolean handled = drain();
        while (force && inFlight > 0) {
            handled = await(null) || handled;
        }

        return handled;
    }

    @Override
    public void shutdown() {
        threads.shutdown();
        try {
            // the messages in flight are the ones of a worker that failed: their handlers still end properly
            threads.awaitTermination(1, TimeUnit.MINUTES);
        } catch (InterruptedException e) {
            threads.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private boolean drain() {
        boolean handled = false;
        for (Runnable completion = completions.poll(); completion != null; completion = completions.poll()) {
            complete(completion);
            handled = true;
        }

        return handled;
    }

    private void complete(Runnable completion) {
        --inFlight;
        completion.run();
    }
}
