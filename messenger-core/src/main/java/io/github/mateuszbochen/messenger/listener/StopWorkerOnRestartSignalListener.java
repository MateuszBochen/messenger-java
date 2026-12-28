/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.listener;

import io.github.mateuszbochen.messenger.WorkerRestarter;
import io.github.mateuszbochen.messenger.event.EventSubscriber;
import io.github.mateuszbochen.messenger.event.ListenerRegistry;
import io.github.mateuszbochen.messenger.event.WorkerRunningEvent;
import io.github.mateuszbochen.messenger.event.WorkerStartedEvent;
import io.github.mateuszbochen.messenger.util.KeyValueStore;
import io.github.mateuszbochen.messenger.worker.Worker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.time.InstantSource;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.stream.Stream;

/** Stops the workers that were started before {@link WorkerRestarter} sent its signal. One instance can serve several workers. */
public class StopWorkerOnRestartSignalListener implements EventSubscriber {

    public static final String RESTART_REQUESTED_TIMESTAMP_KEY = "workers.restart_requested_timestamp";

    private static final Logger LOGGER = LoggerFactory.getLogger(StopWorkerOnRestartSignalListener.class);

    private final KeyValueStore store;
    private final InstantSource clock;
    private final Map<Worker, Instant> startedAt = Collections.synchronizedMap(new WeakHashMap<>());

    public StopWorkerOnRestartSignalListener(KeyValueStore store) {
        this(store, InstantSource.system());
    }

    public StopWorkerOnRestartSignalListener(KeyValueStore store, InstantSource clock) {
        this.store = store;
        this.clock = clock;
    }

    /** @param transportName the transport whose workers the signal is for, or null for all workers */
    public static String key(String transportName) {
        return transportName == null ? RESTART_REQUESTED_TIMESTAMP_KEY : RESTART_REQUESTED_TIMESTAMP_KEY + "." + transportName;
    }

    @Override
    public void subscribe(ListenerRegistry registry) {
        registry.addListener(WorkerStartedEvent.class, event -> startedAt.put(event.worker(), clock.instant()));
        registry.addListener(WorkerRunningEvent.class, event -> {
            if (shouldRestart(event.getWorker())) {
                event.getWorker().stop();
                LOGGER.info("Worker stopped because a restart was requested.");
            }
        });
    }

    private boolean shouldRestart(Worker worker) {
        Instant started = startedAt.get(worker);

        return started != null && Stream.concat(Stream.of(key(null)), worker.getMetadata().transportNames().stream().map(StopWorkerOnRestartSignalListener::key))
            .map(store::get)
            .anyMatch(requestedAt -> requestedAt != null && started.isBefore(Instant.parse(requestedAt)));
    }
}
