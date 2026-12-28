/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.failure;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.MessageBus;
import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import io.github.mateuszbochen.messenger.exception.LogicException;
import io.github.mateuszbochen.messenger.exception.MessageDecodingFailedException;
import io.github.mateuszbochen.messenger.stamp.NonSendableStamp;
import io.github.mateuszbochen.messenger.stamp.SentToFailureTransportStamp;
import io.github.mateuszbochen.messenger.stamp.TransportMessageIdStamp;
import io.github.mateuszbochen.messenger.stamp.TrustStamp;
import io.github.mateuszbochen.messenger.stamp.UnverifiedDecodingFailureStamp;
import io.github.mateuszbochen.messenger.transport.ListableReceiver;
import io.github.mateuszbochen.messenger.transport.MessageCountAware;
import io.github.mateuszbochen.messenger.transport.Receiver;
import io.github.mateuszbochen.messenger.util.ServiceLocator;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads and removes the messages pending in the failure transports.
 *
 * <p>This is what the {@code messenger:failed:*} commands are built on, so that listing, inspecting, removing and redispatching a failed message
 * can also be done from outside the console. A null transport name means the global failure transport.
 */
public final class FailedMessageRepository {

    private final ServiceLocator<? extends Receiver> failureTransports;
    private final String globalFailureTransportName;
    private final MessageBus messageBus;

    /** @param messageBus only needed by {@link #redispatch}, can be null */
    public FailedMessageRepository(ServiceLocator<? extends Receiver> failureTransports, String globalFailureTransportName, MessageBus messageBus) {
        this.failureTransports = failureTransports;
        this.globalFailureTransportName = globalFailureTransportName;
        this.messageBus = messageBus;
    }

    /** Returns the id of a message in its transport, or null. */
    public static Object getMessageId(Envelope envelope) {
        TransportMessageIdStamp stamp = envelope.last(TransportMessageIdStamp.class);

        return stamp == null ? null : stamp.id();
    }

    /** Strips the stamps that must not survive a redispatch. */
    public static Envelope prepareForRedispatch(Envelope envelope) {
        TrustStamp trust = envelope.last(TrustStamp.class);
        // DecodeFailedMessageMiddleware needs these non-sendable stamps to keep the stamps of an unverified decoding failure away from a signed message,
        // and a signing transport needs the second one: without its ReceivedStamp, the message would look dispatched in this process
        Envelope prepared = envelope.withoutStampsOfType(NonSendableStamp.class)
            .withoutAll(TransportMessageIdStamp.class)
            .with(envelope.all(UnverifiedDecodingFailureStamp.class))
            .with(trust == null ? TrustStamp.untrusted() : trust);

        // DecodeFailedMessageMiddleware needs it to find the serializer of a decoding failure, and removes it once decoded
        return envelope.getMessage() instanceof MessageDecodingFailedException ? prepared : prepared.withoutAll(SentToFailureTransportStamp.class);
    }

    public List<String> getTransportNames() {
        return List.copyOf(failureTransports.names());
    }

    public String getGlobalTransportName() {
        return globalFailureTransportName;
    }

    public boolean supportsListing(String transport) {
        return getReceiver(transport) instanceof ListableReceiver;
    }

    /** Returns the number of pending messages, or null when the transport cannot count them. */
    public Integer count(String transport) {
        return getReceiver(transport) instanceof MessageCountAware countAware ? countAware.getMessageCount() : null;
    }

    /** Returns a message, or null when it does not exist. */
    public Envelope find(Object id, String transport) {
        return getListableReceiver(transport).find(id);
    }

    /** @param limit bounds the number of messages that match the filter, null means no limit */
    public List<Envelope> all(String transport, FailedMessageFilter filter, Integer limit) {
        ListableReceiver receiver = getListableReceiver(transport);
        List<Envelope> envelopes = new ArrayList<>();
        for (Envelope envelope : receiver.all(filter.isEmpty() ? limit : null)) {
            if (limit != null && envelopes.size() >= limit) {
                break;
            }
            if (filter.test(envelope)) {
                envelopes.add(envelope);
            }
        }

        return envelopes;
    }

    public void remove(Envelope envelope, String transport) {
        getReceiver(transport).reject(envelope);
    }

    /** Dispatches the message again and drops it from the failure transport. */
    public void redispatch(Envelope envelope, String transport) {
        if (messageBus == null) {
            throw new LogicException("Cannot redispatch a failed message without a message bus.");
        }
        messageBus.dispatch(prepareForRedispatch(envelope));
        // ack rather than reject: the failure transport is done with this message
        getReceiver(transport).ack(envelope);
    }

    public Receiver getReceiver(String transport) {
        String name = transport == null ? globalFailureTransportName : transport;
        String available = String.join("\", \"", getTransportNames());
        if (name == null) {
            throw new InvalidArgumentException("No default failure transport is defined. Available transports are: \"%s\".".formatted(available));
        }
        if (!failureTransports.has(name)) {
            throw new InvalidArgumentException("The \"%s\" failure transport was not found. Available transports are: \"%s\".".formatted(name, available));
        }

        return failureTransports.get(name);
    }

    private ListableReceiver getListableReceiver(String transport) {
        if (getReceiver(transport) instanceof ListableReceiver receiver) {
            return receiver;
        }
        throw new InvalidArgumentException("The \"%s\" failure transport does not support listing messages.".formatted(transport == null ? globalFailureTransportName : transport));
    }
}
