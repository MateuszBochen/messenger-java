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
import io.github.mateuszbochen.messenger.exception.InvalidMessageSignatureException;
import io.github.mateuszbochen.messenger.exception.LogicException;
import io.github.mateuszbochen.messenger.exception.MessageDecodingFailedException;
import io.github.mateuszbochen.messenger.exception.UnrecoverableException;
import io.github.mateuszbochen.messenger.exception.UnrecoverableMessageHandlingException;
import io.github.mateuszbochen.messenger.stamp.BusNameStamp;
import io.github.mateuszbochen.messenger.stamp.NonSendableStamp;
import io.github.mateuszbochen.messenger.stamp.ReceivedStamp;
import io.github.mateuszbochen.messenger.stamp.SentToFailureTransportStamp;
import io.github.mateuszbochen.messenger.stamp.Stamp;
import io.github.mateuszbochen.messenger.stamp.TransportMessageIdStamp;
import io.github.mateuszbochen.messenger.stamp.TrustStamp;
import io.github.mateuszbochen.messenger.stamp.UnverifiedDecodingFailureStamp;
import io.github.mateuszbochen.messenger.transport.serialization.MessageSerializer;
import io.github.mateuszbochen.messenger.util.ServiceLocator;
import io.github.mateuszbochen.messenger.util.Throwables;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/** Replays the transport serializer when a message could not be decoded initially. */
public final class DecodeFailedMessageMiddleware implements Middleware {

    private final ServiceLocator<? extends MessageSerializer> serializers;
    private final Set<String> failureTransportNames;

    /**
     * @param serializers           the serializers by transport name
     * @param failureTransportNames the names of the failure transports, whose messages tell the transport they were first received from
     */
    public DecodeFailedMessageMiddleware(ServiceLocator<? extends MessageSerializer> serializers, Collection<String> failureTransportNames) {
        this.serializers = serializers;
        this.failureTransportNames = Set.copyOf(failureTransportNames);
    }

    @Override
    public Envelope handle(Envelope envelope, MiddlewareStack stack) {
        if (!(envelope.getMessage() instanceof MessageDecodingFailedException message)) {
            return stack.next().handle(envelope, stack);
        }

        Envelope decodedEnvelope = decode(message, findTransportName(envelope));
        boolean received = envelope.has(ReceivedStamp.class);
        UnverifiedDecodingFailureStamp unverified = envelope.last(UnverifiedDecodingFailureStamp.class);
        TrustStamp trust = envelope.last(TrustStamp.class);
        TrustStamp decodedTrust = decodedEnvelope.last(TrustStamp.class);
        boolean trusted = trust != null && trust.isTrusted();
        boolean decodedTrusted = decodedTrust != null && decodedTrust.isTrusted();
        envelope = envelope.withoutAll(UnverifiedDecodingFailureStamp.class).withoutAll(TrustStamp.class);
        decodedEnvelope = decodedEnvelope.withoutAll(TrustStamp.class);

        if (!trusted && decodedTrusted) {
            BusNameStamp busName = decodedEnvelope.last(BusNameStamp.class);
            BusNameStamp failureBusName = envelope.last(BusNameStamp.class);
            // the bus of the failure was chosen from stamps that nothing verified
            if (busName != null && failureBusName != null && !busName.equals(failureBusName)) {
                throw new InvalidMessageSignatureException("The unverified decoding failure of message \"%s\" is on the \"%s\" bus, but the message belongs to the \"%s\" bus.".formatted(
                    decodedEnvelope.getMessage().getClass().getName(), failureBusName.busName(), busName.busName()));
            }
            envelope = new Envelope(message, withoutUnverifiedStamps(envelope, unverified));
        }

        // the failed envelope holds the stamps its own decoding kept and the ones added since: they replace the decoded stamps of the same class
        List<Stamp> stamps = new ArrayList<>(envelope.allStamps());
        for (Stamp stamp : decodedEnvelope.allStamps()) {
            if (!envelope.has(stamp.getClass())) {
                stamps.add(stamp);
            }
        }
        envelope = new Envelope(decodedEnvelope.getMessage(), stamps);
        if (trust != null || decodedTrust != null) {
            // the message gets the stamps of the failure: it is trusted only when both were
            envelope = envelope.with(trusted && decodedTrusted ? decodedTrust : TrustStamp.untrusted());
        }
        if (!received) {
            // a failure redispatched from the failure transport keeps this stamp only to find its serializer
            envelope = envelope.withoutAll(SentToFailureTransportStamp.class);
        }

        // the default stamps middleware saw the failure, not the decoded message
        return stack.next().handle(AddDefaultStampsMiddleware.addDefaultStamps(envelope), stack);
    }

    private String findTransportName(Envelope envelope) {
        ReceivedStamp receivedStamp = envelope.last(ReceivedStamp.class);
        SentToFailureTransportStamp failureStamp = envelope.last(SentToFailureTransportStamp.class);
        // a failure received from a failure transport, or redispatched from it, is decoded by the serializer of its original transport
        if (failureStamp != null && (receivedStamp == null || failureTransportNames.contains(receivedStamp.transportName()))) {
            return failureStamp.originalReceiverName();
        }
        if (receivedStamp == null) {
            throw new LogicException("A ReceivedStamp is required to decode a serialized envelope message.");
        }

        return receivedStamp.transportName();
    }

    private Envelope decode(MessageDecodingFailedException message, String transportName) {
        if (!serializers.has(transportName)) {
            throw new LogicException("No serializer is configured for the \"%s\" transport.".formatted(transportName));
        }
        Envelope decodedEnvelope;
        try {
            decodedEnvelope = serializers.get(transportName).decode(message.getEncodedEnvelope());
        } catch (MessageDecodingFailedException e) {
            // the stamps of a thrown failure are lost and its retries cannot be counted, so it should not be retried
            throw e.getCause() instanceof UnrecoverableException ? Throwables.sneakyThrow(e.getCause()) : new UnrecoverableMessageHandlingException(e.getMessage(), e);
        }
        if (decodedEnvelope.getMessage() instanceof MessageDecodingFailedException failure) {
            // retry listeners look at the thrown exception only: surface an unrecoverable cause so that the message skips retries
            throw failure.getCause() instanceof UnrecoverableException ? Throwables.sneakyThrow(failure.getCause()) : failure;
        }

        return decodedEnvelope;
    }

    /**
     * Drops the stamps an unverified failure was decoded with, which must not reach a signed message: the ones added since are kept, and the
     * original transport, which already chose the serializer and routes the message to its handlers.
     */
    private static List<Stamp> withoutUnverifiedStamps(Envelope envelope, UnverifiedDecodingFailureStamp unverified) {
        Set<Stamp> unverifiedStamps = Collections.newSetFromMap(new IdentityHashMap<>());
        if (unverified != null) {
            unverifiedStamps.addAll(unverified.stamps());
        }
        // without the marker of a signing serializer, the stamps added since are the ones no transport can carry, and the id the receiver gave the failure
        Stamp transportMessageId = envelope.last(TransportMessageIdStamp.class);

        return envelope.allStamps().stream().filter(stamp -> stamp instanceof SentToFailureTransportStamp
            || (unverified == null ? stamp instanceof NonSendableStamp || stamp == transportMessageId : !unverifiedStamps.contains(stamp))).toList();
    }
}
