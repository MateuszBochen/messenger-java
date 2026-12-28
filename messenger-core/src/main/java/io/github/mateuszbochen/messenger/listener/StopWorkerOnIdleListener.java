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

/**
 * Stops the worker as soon as its receivers return no message.
 *
 * <p>The worker handles every message that is available and exits without sleeping.
 */
public class StopWorkerOnIdleListener implements EventSubscriber {

    private static final Logger LOGGER = LoggerFactory.getLogger(StopWorkerOnIdleListener.class);

    @Override
    public void subscribe(ListenerRegistry registry) {
        registry.addListener(WorkerRunningEvent.class, event -> {
            if (event.isWorkerIdle()) {
                event.getWorker().stop();
                LOGGER.info("Worker stopped because no message was available");
            }
        });
    }
}
