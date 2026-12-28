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

import io.github.mateuszbochen.messenger.MessageBus;
import io.github.mateuszbochen.messenger.event.EventSubscriber;
import io.github.mateuszbochen.messenger.event.ListenerRegistry;
import io.github.mateuszbochen.messenger.event.WorkerMessageFailedEvent;
import io.github.mateuszbochen.messenger.failure.FailureMessageDispatcher;
import io.github.mateuszbochen.messenger.stamp.SentToFailureTransportStamp;

/**
 * Dispatches the failure message of a message that a worker gives up on, in place of sending the message to a failure transport.
 *
 * <p>It also dispatches, first, the failure messages of the delayed messages that failed in their handlers while the message was handled,
 * since they failed with it. It runs after the retry listener decided whether the message is retried, and before the failure transport
 * listener, which it tells to skip the message once its failure message is dispatched. When the failure message cannot be dispatched, the
 * message is sent to the failure transport as if it had none.
 */
public final class DispatchOnFailureListener implements EventSubscriber {

    private final MessageBus bus;

    public DispatchOnFailureListener(MessageBus bus) {
        this.bus = bus;
    }

    @Override
    public void subscribe(ListenerRegistry registry) {
        registry.addListener(WorkerMessageFailedEvent.class, 0, this::onMessageFailed);
    }

    private void onMessageFailed(WorkerMessageFailedEvent event) {
        if (!event.willRetry() && FailureMessageDispatcher.dispatch(bus, event.getEnvelope(), event.getThrowable())) {
            event.addStamps(new SentToFailureTransportStamp(event.getReceiverName()));
        }
    }
}
