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

import io.github.mateuszbochen.messenger.util.Throwables;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;

/**
 * Buffers messages, and processes them once the batch is full or once no message came for a while.
 *
 * <p>The buffer is thread-safe. {@link #process(List)} can be called by several threads at the same time, each one with its own jobs,
 * when the worker handles messages in parallel.
 */
public abstract class AbstractBatchHandler<M, R> implements BatchHandler<M, R> {

    /** A message and the means to tell its outcome. */
    public record Job<M, R>(M message, Acknowledger<R> acknowledger) {
    }

    private final InstantSource clock;
    private final Object lock = new Object();
    private List<Job<M, R>> jobs = new ArrayList<>();
    private Instant lastMessageAt;

    protected AbstractBatchHandler() {
        this(InstantSource.system());
    }

    protected AbstractBatchHandler(InstantSource clock) {
        this.clock = clock;
    }

    /**
     * Completes the jobs in the list. Each job must be acked or nacked; when this method throws, the remaining ones are nacked.
     */
    protected abstract void process(List<Job<M, R>> jobs) throws Exception;

    protected int getBatchSize() {
        return 10;
    }

    /** Returns how long an incomplete batch waits for another message, or null to wait until the worker stops or 30 seconds passed. */
    protected Duration getIdleTimeout() {
        return Duration.ofSeconds(1);
    }

    @Override
    public final int handle(M message, Acknowledger<R> acknowledger) throws Exception {
        int size;
        synchronized (lock) {
            add(new Job<>(message, acknowledger));
            size = jobs.size();
            if (!shouldFlush()) {
                return size;
            }
        }
        if (acknowledger.deferFlush()) {
            return size;
        }
        flush(true);

        return 0;
    }

    @Override
    public final R handle(M message) throws Exception {
        Acknowledger<R> acknowledger = new Acknowledger<>(getClass().getName());
        List<Job<M, R>> batch;
        synchronized (lock) {
            add(new Job<>(message, acknowledger));
            batch = drain();
        }
        processOrNack(batch);
        if (acknowledger.getError() != null) {
            throw Throwables.sneakyThrow(acknowledger.getError());
        }

        return acknowledger.getResult();
    }

    @Override
    public final void flush(boolean force) throws Exception {
        List<Job<M, R>> batch;
        synchronized (lock) {
            if (!force && !shouldFlush()) {
                return;
            }
            batch = drain();
        }
        if (!batch.isEmpty()) {
            processOrNack(batch);
        }
    }

    private void processOrNack(List<Job<M, R>> batch) throws Exception {
        try {
            process(batch);
        } catch (Throwable e) {
            for (Job<M, R> job : batch) {
                if (!job.acknowledger().isAcknowledged()) {
                    job.acknowledger().nack(e);
                }
            }
            throw e;
        }
    }

    private void add(Job<M, R> job) {
        jobs.add(job);
        lastMessageAt = clock.instant();
    }

    private List<Job<M, R>> drain() {
        List<Job<M, R>> batch = jobs;
        jobs = new ArrayList<>();

        return batch;
    }

    private boolean shouldFlush() {
        if (jobs.size() >= getBatchSize()) {
            return true;
        }
        Duration idleTimeout = getIdleTimeout();

        return idleTimeout != null && lastMessageAt != null && !clock.instant().isBefore(lastMessageAt.plus(idleTimeout));
    }
}
