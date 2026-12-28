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
import io.github.mateuszbochen.messenger.inbox.Inbox;
import io.github.mateuszbochen.messenger.stamp.FlushBatchHandlersStamp;
import io.github.mateuszbochen.messenger.stamp.MessageIdStamp;
import io.github.mateuszbochen.messenger.stamp.NoAutoAckStamp;
import io.github.mateuszbochen.messenger.stamp.ReceivedStamp;
import io.github.mateuszbochen.messenger.stamp.SentToFailureTransportStamp;
import io.github.mateuszbochen.messenger.util.ServiceLocator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.Set;

/**
 * Records the received messages in the inbox of their transport, and skips the handlers of the messages it recorded already.
 *
 * <p>The inbox records a message before its handlers run, in the database transaction of the handlers. The middleware that opens that
 * transaction must run before this one. A message retried from a failure transport is recorded for the transport it failed on. A message
 * without a {@link MessageIdStamp} is handled without being recorded, and so is a message that a batch handler buffers, since the batch
 * handles the message later.
 */
public final class InboxMiddleware implements Middleware {

    private static final Logger LOGGER = LoggerFactory.getLogger(InboxMiddleware.class);

    private final ServiceLocator<? extends Inbox> inboxes;
    private final Set<String> failureTransportNames;

    /** @param inboxes the inboxes, by name of the transport they record the messages of */
    public InboxMiddleware(ServiceLocator<? extends Inbox> inboxes, Collection<String> failureTransportNames) {
        this.inboxes = inboxes;
        this.failureTransportNames = Set.copyOf(failureTransportNames);
    }

    @Override
    public Envelope handle(Envelope envelope, MiddlewareStack stack) {
        String transportName = getTransportName(envelope);
        if (transportName == null) {
            return stack.next().handle(envelope, stack);
        }
        String messageClass = envelope.getMessage().getClass().getName();
        MessageIdStamp messageId = envelope.last(MessageIdStamp.class);
        if (messageId == null) {
            LOGGER.warn("The inbox of the \"{}\" transport cannot record message {} without an id", transportName, messageClass);

            return stack.next().handle(envelope, stack);
        }
        Inbox inbox = inboxes.get(transportName);
        if (!inbox.record(transportName, messageId.id())) {
            LOGGER.info("Skipping message {}, recorded already by the inbox of the \"{}\" transport", messageClass, transportName);

            return envelope;
        }
        envelope = stack.next().handle(envelope, stack);
        if (envelope.has(NoAutoAckStamp.class)) {
            inbox.forget(transportName, messageId.id());
        }

        return envelope;
    }

    /** Returns the name of the transport whose inbox records the envelope, or null. */
    String getConsumer(Envelope envelope) {
        return envelope.has(MessageIdStamp.class) ? getTransportName(envelope) : null;
    }

    private String getTransportName(Envelope envelope) {
        ReceivedStamp receivedStamp = envelope.last(ReceivedStamp.class);
        // the inbox decided about each message of a batch when the batch handler buffered the message
        if (receivedStamp == null || envelope.has(FlushBatchHandlersStamp.class)) {
            return null;
        }
        String transportName = receivedStamp.transportName();
        // the stamp is trusted only when the configuration says that the message comes from a failure transport
        SentToFailureTransportStamp failureStamp = envelope.last(SentToFailureTransportStamp.class);
        if (failureStamp != null && failureTransportNames.contains(transportName)) {
            transportName = failureStamp.originalReceiverName();
        }

        return inboxes.has(transportName) ? transportName : null;
    }
}
