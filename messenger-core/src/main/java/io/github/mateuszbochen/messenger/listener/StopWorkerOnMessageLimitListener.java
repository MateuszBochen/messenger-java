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
import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Stops the worker once it processed a number of messages. Use one instance per worker. */
public class StopWorkerOnMessageLimitListener implements EventSubscriber {

    private static final Logger LOGGER = LoggerFactory.getLogger(StopWorkerOnMessageLimitListener.class);

    private final int maximumNumberOfMessages;
    private int receivedMessages;

    public StopWorkerOnMessageLimitListener(int maximumNumberOfMessages) {
        if (maximumNumberOfMessages <= 0) {
            throw new InvalidArgumentException("Message limit must be greater than zero.");
        }
        this.maximumNumberOfMessages = maximumNumberOfMessages;
    }

    @Override
    public void subscribe(ListenerRegistry registry) {
        registry.addListener(WorkerRunningEvent.class, event -> {
            if (!event.isWorkerIdle() && ++receivedMessages >= maximumNumberOfMessages) {
                receivedMessages = 0;
                event.getWorker().stop();
                LOGGER.info("Worker stopped due to maximum count of {} messages processed", maximumNumberOfMessages);
            }
        });
    }
}
