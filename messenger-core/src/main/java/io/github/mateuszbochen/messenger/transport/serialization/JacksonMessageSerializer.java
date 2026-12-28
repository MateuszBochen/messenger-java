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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import io.github.mateuszbochen.messenger.exception.LogicException;
import io.github.mateuszbochen.messenger.exception.MessageDecodingFailedException;
import io.github.mateuszbochen.messenger.stamp.HandledStamp;
import io.github.mateuszbochen.messenger.stamp.NonSendableStamp;
import io.github.mateuszbochen.messenger.stamp.SerializedMessageStamp;
import io.github.mateuszbochen.messenger.stamp.SerializerStamp;
import io.github.mateuszbochen.messenger.stamp.Stamp;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Encodes messages as JSON. The type of the message and its stamps are sent as headers. */
public class JacksonMessageSerializer implements MessageSerializer {

    static final String TYPE_HEADER = "type";
    static final String STAMP_HEADER_PREFIX = "X-Message-Stamp-";

    private final MessageTypes messageTypes;
    private final ObjectMapper objectMapper;
    private final StampCodec stampCodec;

    public JacksonMessageSerializer(MessageTypes messageTypes) {
        this(messageTypes, JsonMappers.create());
    }

    /** @param objectMapper encodes the messages; the stamps always use the default configuration */
    public JacksonMessageSerializer(MessageTypes messageTypes, ObjectMapper objectMapper) {
        this(messageTypes, objectMapper, new StampCodec(JsonMappers.create(), objectMapper, messageTypes));
    }

    public JacksonMessageSerializer(MessageTypes messageTypes, ObjectMapper objectMapper, StampCodec stampCodec) {
        this.messageTypes = messageTypes;
        this.objectMapper = objectMapper;
        this.stampCodec = stampCodec;
    }

    @Override
    public Envelope decode(EncodedEnvelope encodedEnvelope) {
        // a failure keeps the stamps that decode, so that its retries are counted
        List<Stamp> stamps = new ArrayList<>();
        MessageDecodingFailedException stampFailure = decodeStamps(encodedEnvelope, stamps);

        // encode() sends a failure under its own class when the envelope it carries has no type: decode that envelope, never a failure built from the body
        if (MessageDecodingFailedException.class.getName().equals(encodedEnvelope.header(TYPE_HEADER))) {
            encodedEnvelope = encodedEnvelope.withoutHeaders(TYPE_HEADER);
        }
        if (encodedEnvelope.body().isEmpty() || encodedEnvelope.headers().isEmpty()) {
            return MessageDecodingFailedException.wrap(encodedEnvelope, "Encoded envelope should have at least a body and some headers, or maybe you should implement your own serializer.", null).with(stamps);
        }
        String type = encodedEnvelope.header(TYPE_HEADER);
        if (type == null || type.isEmpty()) {
            return MessageDecodingFailedException.wrap(encodedEnvelope, "Encoded envelope does not have a \"type\" header.", null).with(stamps);
        }
        if (stampFailure != null) {
            return MessageDecodingFailedException.wrap(encodedEnvelope, stampFailure.getMessage(), stampFailure).with(stamps);
        }

        Object message;
        try {
            Class<?> messageClass = messageTypes.classOf(type);
            ObjectReader reader = objectMapper.readerFor(messageClass);
            Class<?> view = findView(stamps);
            message = (view == null ? reader : reader.withView(view)).readValue(encodedEnvelope.body());
            if (message == null) {
                throw new MessageDecodingFailedException("the body is empty.", null);
            }
        } catch (JsonProcessingException | RuntimeException e) {
            return MessageDecodingFailedException.wrap(encodedEnvelope, "Could not decode message: " + e.getMessage(), e).with(stamps);
        }
        stamps.add(new SerializedMessageStamp(encodedEnvelope.body(), this, message));

        return new Envelope(message, stamps);
    }

    @Override
    public EncodedEnvelope encode(Envelope envelope) {
        Object message = envelope.getMessage();
        // a decoding failure sends its original envelope again, whose headers describe the original body
        EncodedEnvelope failed = message instanceof MessageDecodingFailedException failure ? failure.getEncodedEnvelope() : null;

        Map<String, String> headers = new LinkedHashMap<>();
        if (failed != null) {
            headers.putAll(failed.headers());
        }
        headers.putIfAbsent(TYPE_HEADER, messageTypes.nameOf(message.getClass()));
        encodeStamps(envelope, headers);
        if (failed != null) {
            return new EncodedEnvelope(failed.body(), headers);
        }
        headers.put("Content-Type", "application/json");

        return new EncodedEnvelope(encodeBody(envelope), headers);
    }

    private String encodeBody(Envelope envelope) {
        Object message = envelope.getMessage();
        SerializedMessageStamp serialized = envelope.last(SerializedMessageStamp.class);
        if (serialized != null && serialized.isReusable(this, message)) {
            return serialized.serializedMessage();
        }
        try {
            Class<?> view = findView(envelope.allStamps());

            return (view == null ? objectMapper.writer() : objectMapper.writerWithView(view)).writeValueAsString(message);
        } catch (JsonProcessingException e) {
            throw new LogicException("Could not encode message \"%s\": %s".formatted(message.getClass().getName(), e.getMessage()), e);
        }
    }

    private void encodeStamps(Envelope envelope, Map<String, String> headers) {
        envelope.withoutStampsOfType(NonSendableStamp.class).all().forEach((stampClass, stamps) -> {
            if (stampClass == HandledStamp.class) {
                // handler results are for synchronous callers: retries only need the names of the handlers that already ran
                stamps = stamps.stream().<Stamp>map(stamp -> new HandledStamp(null, ((HandledStamp) stamp).handlerName())).toList();
            }
            headers.put(STAMP_HEADER_PREFIX + stampClass.getName(), stampCodec.encode(stamps));
        });
    }

    /** Adds the stamps that decode to the list, and returns the first failure or null. */
    private MessageDecodingFailedException decodeStamps(EncodedEnvelope encodedEnvelope, List<Stamp> stamps) {
        MessageDecodingFailedException failure = null;
        for (Map.Entry<String, String> header : encodedEnvelope.headers().entrySet()) {
            if (!header.getKey().startsWith(STAMP_HEADER_PREFIX)) {
                continue;
            }
            try {
                Class<? extends Stamp> stampClass = stampCodec.loadClass(header.getKey().substring(STAMP_HEADER_PREFIX.length()), Stamp.class);
                // encoding strips these stamps, so they never come from a transport
                if (!NonSendableStamp.class.isAssignableFrom(stampClass)) {
                    stamps.addAll(stampCodec.decode(stampClass, header.getValue()));
                }
            } catch (MessageDecodingFailedException e) {
                failure = failure == null ? e : failure;
            }
        }

        return failure;
    }

    private static Class<?> findView(List<Stamp> stamps) {
        String view = null;
        for (Stamp stamp : stamps) {
            if (stamp instanceof SerializerStamp serializerStamp) {
                view = serializerStamp.view();
            }
        }
        if (view == null) {
            return null;
        }
        try {
            return Class.forName(view, false, Objects.requireNonNullElse(Thread.currentThread().getContextClassLoader(), JacksonMessageSerializer.class.getClassLoader()));
        } catch (ClassNotFoundException | LinkageError e) {
            throw new InvalidArgumentException("The JSON view \"%s\" does not exist.".formatted(view), e);
        }
    }
}
