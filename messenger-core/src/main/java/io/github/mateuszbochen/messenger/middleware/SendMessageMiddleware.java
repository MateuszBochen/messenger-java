/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.middleware;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.event.EventDispatcher;
import io.github.mateuszbochen.messenger.event.MessageSentToTransportsEvent;
import io.github.mateuszbochen.messenger.event.SendMessageToTransportsEvent;
import io.github.mateuszbochen.messenger.exception.NoSenderForMessageException;
import io.github.mateuszbochen.messenger.stamp.BatchStamp;
import io.github.mateuszbochen.messenger.stamp.FlushBatchHandlersStamp;
import io.github.mateuszbochen.messenger.stamp.OutboxStamp;
import io.github.mateuszbochen.messenger.stamp.ReceivedStamp;
import io.github.mateuszbochen.messenger.stamp.RedispatchStamp;
import io.github.mateuszbochen.messenger.stamp.SentStamp;
import io.github.mateuszbochen.messenger.stamp.TransportNamesStamp;
import io.github.mateuszbochen.messenger.stamp.TrustStamp;
import io.github.mateuszbochen.messenger.transport.OutboxSender;
import io.github.mateuszbochen.messenger.transport.Sender;
import io.github.mateuszbochen.messenger.transport.SendersLocator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;

/** Sends a message to its transports instead of handling it, when it has some. */
public class SendMessageMiddleware implements Middleware {

    private static final Logger LOGGER = LoggerFactory.getLogger(SendMessageMiddleware.class);

    private final SendersLocator sendersLocator;
    private final EventDispatcher eventDispatcher;
    private final boolean allowNoSenders;

    public SendMessageMiddleware(SendersLocator sendersLocator) {
        this(sendersLocator, EventDispatcher.none(), true);
    }

    /** @param allowNoSenders when false, a message without transport throws a {@link NoSenderForMessageException} */
    public SendMessageMiddleware(SendersLocator sendersLocator, EventDispatcher eventDispatcher, boolean allowNoSenders) {
        this.sendersLocator = sendersLocator;
        this.eventDispatcher = eventDispatcher;
        this.allowNoSenders = allowNoSenders;
    }

    @Override
    public Envelope handle(Envelope envelope, MiddlewareStack stack) {
        String messageClass = envelope.getMessage().getClass().getName();
        ReceivedStamp receivedStamp = envelope.last(ReceivedStamp.class);
        OutboxStamp relayStamp = null;
        Map<String, Sender> senders;
        if (receivedStamp == null || envelope.has(RedispatchStamp.class) && TrustStamp.isExplicitlyTrusted(envelope)) {
            senders = sendersLocator.getSenders(envelope);
            if (senders.isEmpty()) {
                if (!allowNoSenders) {
                    throw new NoSenderForMessageException("No sender for message \"%s\".".formatted(messageClass));
                }

                return stack.next().handle(envelope, stack);
            }
        } else {
            relayStamp = envelope.last(OutboxStamp.class);
            senders = relayStamp == null || relayStamp.transportName().equals(receivedStamp.transportName()) ? Map.of() : getOutboxSenders(envelope, relayStamp);
            if (senders.isEmpty()) {
                // it's a received message, do not send it back
                if (!envelope.has(FlushBatchHandlersStamp.class)) {
                    LOGGER.debug("Received message {}", messageClass);
                }

                return stack.next().handle(envelope, stack);
            }
            LOGGER.debug("Forwarding message {} from the outbox to {}", messageClass, relayStamp.transportName());
        }

        // the redispatch is done once sent: transports that keep the envelope as is, like the sync one, must not trigger it again
        SendMessageToTransportsEvent event = eventDispatcher.dispatch(new SendMessageToTransportsEvent(envelope.withoutAll(RedispatchStamp.class), senders));
        envelope = event.getEnvelope();
        // the sender tells a relayed message from a new one by this stamp
        if (relayStamp != null && relayStamp != envelope.last(OutboxStamp.class)) {
            envelope = envelope.withoutAll(OutboxStamp.class).with(relayStamp);
        }

        BatchStamp batchStamp = envelope.last(BatchStamp.class);
        if (batchStamp != null && batchStamp.defer(envelope, senders, eventDispatcher)) {
            for (Map.Entry<String, Sender> entry : senders.entrySet()) {
                LOGGER.debug("Batching message {} with {} sender", messageClass, entry.getKey());
                envelope = envelope.with(new SentStamp(entry.getValue().getClass().getName(), entry.getKey()));
            }

            return envelope;
        }

        for (Map.Entry<String, Sender> entry : senders.entrySet()) {
            LOGGER.debug("Sending message {} with {} sender", messageClass, entry.getKey());
            envelope = entry.getValue().send(envelope.with(new SentStamp(entry.getValue().getClass().getName(), entry.getKey())));
        }
        eventDispatcher.dispatch(new MessageSentToTransportsEvent(envelope, senders));

        // message should only be sent and not be handled by the next middleware
        return envelope;
    }

    private Map<String, Sender> getOutboxSenders(Envelope envelope, OutboxStamp relayStamp) {
        Map<String, Sender> senders = sendersLocator.getSenders(envelope.with(TransportNamesStamp.of(relayStamp.transportName())));
        // any transport can receive an OutboxStamp: only the outbox of the transport it names gets the message forwarded
        if (senders.isEmpty() || !senders.values().stream().allMatch(sender -> sender instanceof OutboxSender outbox && outbox.canForward(envelope))) {
            LOGGER.warn("Not forwarding message {} to {}: it was not received from the outbox of that transport", envelope.getMessage().getClass().getName(), relayStamp.transportName());

            return Map.of();
        }

        return senders;
    }
}
