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

import io.github.mateuszbochen.messenger.event.EventSubscriber;
import io.github.mateuszbochen.messenger.event.ListenerRegistry;
import io.github.mateuszbochen.messenger.event.WorkerRunningEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.lang.management.MemoryUsage;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Stops the worker once it uses too much memory.
 *
 * <p>By default, the memory in use is the size of the heap that survived the last garbage collection: what the JVM uses at a given time
 * includes garbage, and says nothing about leaks.
 */
public class StopWorkerOnMemoryLimitListener implements EventSubscriber {

    private static final Logger LOGGER = LoggerFactory.getLogger(StopWorkerOnMemoryLimitListener.class);

    private final long memoryLimit;
    private final LongSupplier memoryResolver;

    public StopWorkerOnMemoryLimitListener(long memoryLimit) {
        this(memoryLimit, StopWorkerOnMemoryLimitListener::liveHeapSize);
    }

    /** @param memoryLimit in bytes */
    public StopWorkerOnMemoryLimitListener(long memoryLimit, LongSupplier memoryResolver) {
        this.memoryLimit = memoryLimit;
        this.memoryResolver = memoryResolver;
    }

    @Override
    public void subscribe(ListenerRegistry registry) {
        registry.addListener(WorkerRunningEvent.class, event -> {
            long usedMemory = memoryResolver.getAsLong();
            if (usedMemory > memoryLimit) {
                event.getWorker().stop();
                LOGGER.info("Worker stopped due to memory limit of {} bytes exceeded ({} bytes used)", memoryLimit, usedMemory);
            }
        });
    }

    private static long liveHeapSize() {
        return ManagementFactory.getMemoryPoolMXBeans().stream()
            .filter(pool -> pool.getType() == MemoryType.HEAP)
            .map(MemoryPoolMXBean::getCollectionUsage)
            .filter(Objects::nonNull)
            .mapToLong(MemoryUsage::getUsed)
            .sum();
    }
}
