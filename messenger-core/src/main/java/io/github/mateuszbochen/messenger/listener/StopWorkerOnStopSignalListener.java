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
import io.github.mateuszbochen.messenger.event.WorkerStartedEvent;
import io.github.mateuszbochen.messenger.event.WorkerStoppedEvent;
import io.github.mateuszbochen.messenger.exception.HandlerFailedException;
import io.github.mateuszbochen.messenger.exception.StopWorkerSignal;

/** Stops the worker when a handler throws a {@link StopWorkerSignal}. One instance can serve several workers, each one in its own thread. */
public class StopWorkerOnStopSignalListener implements EventSubscriber {

    // the events of a worker are all dispatched in its thread, and the failed event does not tell which worker it comes from
    private final ThreadLocal<Boolean> stop = new ThreadLocal<>();

    @Override
    public void subscribe(ListenerRegistry registry) {
        registry.addListener(WorkerStartedEvent.class, event -> stop.remove());
        registry.addListener(WorkerMessageFailedEvent.class, this::onMessageFailed);
        registry.addListener(WorkerRunningEvent.class, event -> {
            if (stop.get() != null) {
                event.getWorker().stop();
            }
        });
        registry.addListener(WorkerStoppedEvent.class, event -> stop.remove());
    }

    private void onMessageFailed(WorkerMessageFailedEvent event) {
        Throwable e = event.getThrowable();
        if (e instanceof StopWorkerSignal || e instanceof HandlerFailedException failure && failure.getWrappedExceptions().values().stream().anyMatch(StopWorkerSignal.class::isInstance)) {
            stop.set(true);
        }
    }
}
