/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.transport.serialization;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.exception.MessageDecodingFailedException;
import io.github.mateuszbochen.messenger.stamp.ErrorDetailsStamp;
import io.github.mateuszbochen.messenger.stamp.NonSendableStamp;
import io.github.mateuszbochen.messenger.stamp.ReceivedStamp;
import io.github.mateuszbochen.messenger.stamp.RedeliveryStamp;
import io.github.mateuszbochen.messenger.stamp.SentToFailureTransportStamp;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Exchanges messages with another application: sends no stamps, and ignores the stamps of the messages it receives.
 *
 * <p>Stamp header mappers can still send some stamps, as plain headers. The messages sent back for retries or to a failure transport keep only
 * the stamps that count their retries and describe their failure. Combine with {@code @AsMessage(serializedTypeName = ...)} or
 * {@link MessageTypes} so that both applications agree on the type of the message.
 */
public final class InteropSerializer implements MessageSerializer {

    private static final String STAMP_HEADER_PREFIX = JacksonMessageSerializer.STAMP_HEADER_PREFIX;
    private static final String REDELIVERY_HEADER = STAMP_HEADER_PREFIX + RedeliveryStamp.class.getName();
    private static final Set<String> RETRY_STAMP_HEADERS = Set.of(REDELIVERY_HEADER,
        STAMP_HEADER_PREFIX + ErrorDetailsStamp.class.getName(), STAMP_HEADER_PREFIX + SentToFailureTransportStamp.class.getName());

    private final MessageSerializer inner;
    private final Function<EncodedEnvelope, String> messageType;
    private final List<StampHeaderMapper> stampHeaderMappers;

    public InteropSerializer(MessageSerializer inner) {
        this(inner, null, List.of(new IdentityStampHeaderMapper()));
    }

    /**
     * @param messageType        tells the type of the messages that have no {@code type} header from their encoded envelope, or null; it returns
     *                           null for an unknown type
     * @param stampHeaderMappers the first one that maps a header or a stamp class wins
     */
    public InteropSerializer(MessageSerializer inner, Function<EncodedEnvelope, String> messageType, List<? extends StampHeaderMapper> stampHeaderMappers) {
        this.inner = inner;
        this.messageType = messageType;
        this.stampHeaderMappers = List.copyOf(stampHeaderMappers);
    }

    @Override
    public Envelope decode(EncodedEnvelope encodedEnvelope) {
        Map<String, String> headers = encodedEnvelope.headers();
        String type = encodedEnvelope.header(JacksonMessageSerializer.TYPE_HEADER);
        boolean isTypeUnknown = false;
        if (messageType != null && (type == null || type.isEmpty())) {
            type = messageType.apply(new EncodedEnvelope(encodedEnvelope.body(), headers));
            isTypeUnknown = type == null;
            if (type != null) {
                encodedEnvelope = encodedEnvelope.withHeader(JacksonMessageSerializer.TYPE_HEADER, type);
            }
        }
        // encode() sends stamps only for retries and failure transports, which always add a RedeliveryStamp.
        // The sender of a message can write the same headers, so only the stamps that retries need are read.
        encodedEnvelope = encodedEnvelope.withHeaders(withoutOtherStamps(encodedEnvelope.headers(), headers.containsKey(REDELIVERY_HEADER)));

        Envelope envelope = inner.decode(encodedEnvelope);
        if (isTypeUnknown && envelope.getMessage() instanceof MessageDecodingFailedException failure) {
            // the failure keeps the stamps that decoded, so that its retries are counted
            envelope = MessageDecodingFailedException.wrap(failure.getEncodedEnvelope(), "Encoded envelope does not have a \"type\" header and the message type function returned null.", null).with(envelope.allStamps());
        }
        for (StampHeaderMapper mapper : stampHeaderMappers) {
            // the envelope keeps the stamp classes it already has, from the headers of a retry or from a previous mapper,
            // and the stamps that are never sent cannot come from a transport
            Envelope current = envelope;
            envelope = envelope.with(mapper.toStamps(headers).stream().filter(stamp -> !(stamp instanceof NonSendableStamp) && !current.has(stamp.getClass())).toList());
        }
        // a negative retry count from the sender would make the message retryable again and again, without any delay
        List<RedeliveryStamp> redeliveries = envelope.all(RedeliveryStamp.class);
        List<RedeliveryStamp> valid = redeliveries.stream().filter(stamp -> stamp.retryCount() >= 0).toList();

        return valid.size() == redeliveries.size() ? envelope : envelope.withoutAll(RedeliveryStamp.class).with(valid);
    }

    @Override
    public EncodedEnvelope encode(Envelope envelope) {
        EncodedEnvelope encoded = inner.encode(envelope);
        Envelope sendable = envelope.withoutStampsOfType(NonSendableStamp.class);
        Map<String, String> headers = new LinkedHashMap<>(encoded.headers());
        // the headers of the inner serializer decide how the message is decoded, so a mapper cannot replace them
        stampHeaderMappers.forEach(mapper -> mapper.toHeaders(sendable).forEach(headers::putIfAbsent));
        // Retries and failure transports send a received message back with a RedeliveryStamp and need the stamps that count its retries.
        // A received message relayed elsewhere, by an outbox or a scheduler, has no RedeliveryStamp.
        return encoded.withHeaders(withoutOtherStamps(headers, envelope.has(ReceivedStamp.class) && envelope.has(RedeliveryStamp.class)));
    }

    private static Map<String, String> withoutOtherStamps(Map<String, String> headers, boolean isRetry) {
        Map<String, String> kept = new LinkedHashMap<>(headers);
        kept.keySet().removeIf(name -> name.startsWith(STAMP_HEADER_PREFIX) && !(isRetry && RETRY_STAMP_HEADERS.contains(name)));

        return kept;
    }
}
