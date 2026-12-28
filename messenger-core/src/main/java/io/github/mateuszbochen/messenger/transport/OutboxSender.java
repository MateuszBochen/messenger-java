/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.transport;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.exception.BatchSendFailedException;
import io.github.mateuszbochen.messenger.exception.MessageDecodingFailedException;
import io.github.mateuszbochen.messenger.exception.UnrecoverableMessageHandlingException;
import io.github.mateuszbochen.messenger.stamp.DelayStamp;
import io.github.mateuszbochen.messenger.stamp.ErrorDetailsStamp;
import io.github.mateuszbochen.messenger.stamp.OutboxStamp;
import io.github.mateuszbochen.messenger.stamp.ReceivedStamp;
import io.github.mateuszbochen.messenger.stamp.RedeliveryStamp;
import io.github.mateuszbochen.messenger.stamp.SenderStamp;
import io.github.mateuszbochen.messenger.stamp.SentToFailureTransportStamp;
import io.github.mateuszbochen.messenger.stamp.Stamp;
import io.github.mateuszbochen.messenger.transport.serialization.StampCodec;
import io.github.mateuszbochen.messenger.util.Throwables;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Stores new messages in an outbox transport instead of sending them to their target transport.
 *
 * <p>Consuming the outbox transport forwards the stored messages to the target transport. Redelivered messages went through the outbox already
 * and are sent to the target directly. When the outbox transport sends batches, the new messages of a batch are stored with as few requests as
 * it allows.
 */
public final class OutboxSender implements BatchSender {

    private final Sender target;
    private final Sender outbox;
    private final String targetName;
    private final String outboxName;
    private final String failureTransportName;
    private final StampCodec stampCodec;

    public OutboxSender(Sender target, Sender outbox, String targetName, String outboxName) {
        this(target, outbox, targetName, outboxName, null, new StampCodec());
    }

    /**
     * @param outboxName           the name of the outbox transport
     * @param failureTransportName the name of the failure transport of the outbox transport, or null
     * @param stampCodec           encodes the {@link SenderStamp}s of the messages while they are in the outbox
     */
    public OutboxSender(Sender target, Sender outbox, String targetName, String outboxName, String failureTransportName, StampCodec stampCodec) {
        this.target = target;
        this.outbox = outbox;
        this.targetName = targetName;
        this.outboxName = outboxName;
        this.failureTransportName = failureTransportName;
        this.stampCodec = stampCodec;
    }

    /** Internal: tells whether a received message that carries an {@link OutboxStamp} was stored by this outbox. */
    public boolean canForward(Envelope envelope) {
        ReceivedStamp received = envelope.last(ReceivedStamp.class);
        if (received == null) {
            return false;
        }
        if (outboxName.equals(received.transportName())) {
            return true;
        }
        // retrying the failure transport gives back the messages that the outbox failed to forward
        SentToFailureTransportStamp failure = envelope.last(SentToFailureTransportStamp.class);

        return received.transportName().equals(failureTransportName) && failure != null && outboxName.equals(failure.originalReceiverName());
    }

    @Override
    public Envelope send(Envelope envelope) {
        OutboxStamp outboxStamp = envelope.last(OutboxStamp.class);
        if (outboxStamp != null) {
            // the outbox served the delay and the retry history belongs to the relay
            for (Class<? extends Stamp> stampClass : List.of(OutboxStamp.class, DelayStamp.class, RedeliveryStamp.class, ErrorDetailsStamp.class, SentToFailureTransportStamp.class)) {
                envelope = envelope.withoutAll(stampClass);
            }
            // the relay worker acks the returned envelope on the outbox transport,
            // so the message id given by the target must not shadow the outbox one
            target.send(restoreSenderStamps(envelope, outboxStamp));

            return envelope;
        }
        if (envelope.has(RedeliveryStamp.class)) {
            return target.send(envelope);
        }

        return outbox.send(stampForOutbox(envelope)).withoutAll(OutboxStamp.class);
    }

    @Override
    public Map<Integer, Envelope> sendBatch(Map<Integer, Envelope> envelopes) {
        Map<Integer, Envelope> sent = new LinkedHashMap<>();
        Map<Integer, Throwable> exceptions = new LinkedHashMap<>();
        Map<Integer, Envelope> stored = new LinkedHashMap<>();
        if (outbox instanceof BatchSender) {
            envelopes.forEach((key, envelope) -> {
                if (!envelope.has(OutboxStamp.class) && !envelope.has(RedeliveryStamp.class)) {
                    stored.put(key, stampForOutbox(envelope));
                }
            });
        }
        // storing first keeps an exception other than BatchSendFailedException meaning that no envelope was sent
        if (!stored.isEmpty()) {
            try {
                sent.putAll(((BatchSender) outbox).sendBatch(stored));
            } catch (BatchSendFailedException e) {
                sent.putAll(e.getEnvelopes());
                exceptions.putAll(e.getExceptions());
            }
            sent.replaceAll((key, envelope) -> envelope.withoutAll(OutboxStamp.class));
        }

        for (Map.Entry<Integer, Envelope> entry : envelopes.entrySet()) {
            if (sent.containsKey(entry.getKey()) || exceptions.containsKey(entry.getKey())) {
                continue;
            }
            try {
                sent.put(entry.getKey(), send(entry.getValue()));
            } catch (Throwable e) {
                Throwables.rethrowIfFatal(e);
                envelopes.keySet().stream().filter(key -> !sent.containsKey(key)).forEach(key -> exceptions.putIfAbsent(key, e));
                break;
            }
        }
        if (!exceptions.isEmpty()) {
            throw new BatchSendFailedException(sent, exceptions);
        }

        return sent;
    }

    private Envelope stampForOutbox(Envelope envelope) {
        Map<String, String> senderStamps = new LinkedHashMap<>();
        // the serializer of the outbox drops non-sendable stamps
        envelope.all().forEach((stampClass, stamps) -> {
            if (SenderStamp.class.isAssignableFrom(stampClass)) {
                senderStamps.put(stampClass.getName(), stampCodec.encode(stamps));
            }
        });

        return envelope.with(new OutboxStamp(targetName, senderStamps));
    }

    private Envelope restoreSenderStamps(Envelope envelope, OutboxStamp outboxStamp) {
        if (outboxStamp.senderStamps() == null) {
            return envelope;
        }
        for (Map.Entry<String, String> entry : outboxStamp.senderStamps().entrySet()) {
            try {
                Class<? extends SenderStamp> stampClass = stampCodec.loadClass(entry.getKey(), SenderStamp.class);
                envelope = envelope.withoutAll(stampClass).with(stampCodec.decode(stampClass, entry.getValue()));
            } catch (MessageDecodingFailedException e) {
                throw new UnrecoverableMessageHandlingException("The outbox stamp of the message carries invalid \"%s\" stamps.".formatted(entry.getKey()), e);
            }
        }

        return envelope;
    }
}
