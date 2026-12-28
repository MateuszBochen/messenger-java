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

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.event.EventSubscriber;
import io.github.mateuszbochen.messenger.event.ListenerRegistry;
import io.github.mateuszbochen.messenger.event.WorkerMessageFailedEvent;
import io.github.mateuszbochen.messenger.event.WorkerMessageSkipEvent;
import io.github.mateuszbochen.messenger.stamp.DelayStamp;
import io.github.mateuszbochen.messenger.stamp.ReceivedStamp;
import io.github.mateuszbochen.messenger.stamp.RedeliveryStamp;
import io.github.mateuszbochen.messenger.stamp.SentToFailureTransportStamp;
import io.github.mateuszbochen.messenger.stamp.TransportMessageIdStamp;
import io.github.mateuszbochen.messenger.transport.Sender;
import io.github.mateuszbochen.messenger.util.ServiceLocator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;

/** Sends a rejected message to a failure transport. */
public class SendFailedMessageToFailureTransportListener implements EventSubscriber {

    private static final Logger LOGGER = LoggerFactory.getLogger(SendFailedMessageToFailureTransportListener.class);

    private final ServiceLocator<? extends Sender> failureSenders;
    private final Map<String, String> failureTransportsByName;

    /**
     * @param failureSenders          the senders of the failure transports, by name of the transports that fail to them
     * @param failureTransportsByName the names of the failure transports, by name of the transports that fail to them
     */
    public SendFailedMessageToFailureTransportListener(ServiceLocator<? extends Sender> failureSenders, Map<String, String> failureTransportsByName) {
        this.failureSenders = failureSenders;
        this.failureTransportsByName = failureTransportsByName;
    }

    @Override
    public void subscribe(ListenerRegistry registry) {
        registry.addListener(WorkerMessageFailedEvent.class, -100, this::onMessageFailed);
        registry.addListener(WorkerMessageSkipEvent.class, -100, this::onMessageSkip);
    }

    private void onMessageFailed(WorkerMessageFailedEvent event) {
        String receiverName = event.getReceiverName();
        if (event.willRetry() || !failureSenders.has(receiverName)) {
            return;
        }
        Envelope envelope = event.getEnvelope();
        // avoid re-sending to the failed sender: when the envelope has already been marked as sent to the failure transport of the
        // current receiver (either by a previous run or manually from a listener that wants to opt out of the failure transport)
        SentToFailureTransportStamp stamp = envelope.last(SentToFailureTransportStamp.class);
        if (stamp != null && stamp.originalReceiverName().equals(receiverName) || receiverName.equals(failureTransportsByName.get(receiverName))) {
            return;
        }
        LOGGER.info("Rejected message {} will be sent to the failure transport {}.", envelope.getMessage().getClass().getName(), failureTransportsByName.get(receiverName));
        failureSenders.get(receiverName).send(envelope.with(new SentToFailureTransportStamp(receiverName), new DelayStamp(0), new RedeliveryStamp(0)));
    }

    private void onMessageSkip(WorkerMessageSkipEvent event) {
        Envelope envelope = event.getEnvelope();
        String senderName = event.getReceiverName();
        String failureTransportName = senderName;
        if (envelope.has(SentToFailureTransportStamp.class)) {
            envelope = envelope.with(new SentToFailureTransportStamp(senderName));
            ReceivedStamp received = envelope.last(ReceivedStamp.class);
            failureTransportName = failureSenders.has(senderName) || received == null ? null : received.transportName();
        }
        // a message that was not sent to the failure transport after failing, or whose original transport has no failure transport anymore,
        // goes back to the failure transport it was received from, whose sender is keyed by the transports that fail to it
        for (Map.Entry<String, String> entry : failureTransportsByName.entrySet()) {
            if (entry.getValue().equals(failureTransportName)) {
                senderName = entry.getKey();
                break;
            }
        }
        if (!failureSenders.has(senderName)) {
            return;
        }
        TransportMessageIdStamp messageIdStamp = failureSenders.get(senderName).send(envelope.with(new DelayStamp(0))).last(TransportMessageIdStamp.class);
        if (messageIdStamp != null) {
            event.addStamps(messageIdStamp);
        }
    }
}
