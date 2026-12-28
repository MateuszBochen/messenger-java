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
import io.github.mateuszbochen.messenger.event.WorkerMessageFailedEvent;
import io.github.mateuszbochen.messenger.event.WorkerRunningEvent;
import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Stops the worker once it had a number of failed messages. Use one instance per worker. */
public class StopWorkerOnFailureLimitListener implements EventSubscriber {

    private static final Logger LOGGER = LoggerFactory.getLogger(StopWorkerOnFailureLimitListener.class);

    private final int maximumNumberOfFailures;
    private int failedMessages;

    public StopWorkerOnFailureLimitListener(int maximumNumberOfFailures) {
        if (maximumNumberOfFailures <= 0) {
            throw new InvalidArgumentException("Failure limit must be greater than zero.");
        }
        this.maximumNumberOfFailures = maximumNumberOfFailures;
    }

    @Override
    public void subscribe(ListenerRegistry registry) {
        registry.addListener(WorkerMessageFailedEvent.class, event -> ++failedMessages);
        registry.addListener(WorkerRunningEvent.class, event -> {
            if (!event.isWorkerIdle() && failedMessages >= maximumNumberOfFailures) {
                failedMessages = 0;
                event.getWorker().stop();
                LOGGER.info("Worker stopped due to limit of {} failed message(s) is reached", maximumNumberOfFailures);
            }
        });
    }
}
