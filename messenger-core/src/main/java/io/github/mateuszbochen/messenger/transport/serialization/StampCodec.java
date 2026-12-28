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
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.exception.LogicException;
import io.github.mateuszbochen.messenger.exception.MessageDecodingFailedException;
import io.github.mateuszbochen.messenger.stamp.ChainStamp;
import io.github.mateuszbochen.messenger.stamp.DispatchOnFailureStamp;
import io.github.mateuszbochen.messenger.stamp.FailedMessageStamp;
import io.github.mateuszbochen.messenger.stamp.NonSendableStamp;
import io.github.mateuszbochen.messenger.stamp.Stamp;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Encodes stamps as JSON.
 *
 * <p>The messages held by {@link ChainStamp}, {@link DispatchOnFailureStamp} and {@link FailedMessageStamp} are encoded with their type, and with
 * the stamps of their envelope when they have one.
 */
public final class StampCodec {

    private static final String INVALID = "The data is not a valid \"%s\" representation.";

    private final ObjectMapper stampMapper;
    private final ObjectMapper messageMapper;
    private final MessageTypes messageTypes;
    private final ClassLoader classLoader;

    /** Creates a codec for the stamps that hold no message. */
    public StampCodec() {
        this(JsonMappers.create(), JsonMappers.create(), MessageTypes.builder().build());
    }

    /**
     * @param stampMapper   encodes the stamps
     * @param messageMapper encodes the messages held by stamps
     */
    public StampCodec(ObjectMapper stampMapper, ObjectMapper messageMapper, MessageTypes messageTypes) {
        this.stampMapper = stampMapper;
        this.messageMapper = messageMapper;
        this.messageTypes = messageTypes;
        this.classLoader = Objects.requireNonNullElse(Thread.currentThread().getContextClassLoader(), StampCodec.class.getClassLoader());
    }

    /** Encodes stamps of the same class. */
    public String encode(List<? extends Stamp> stamps) {
        ArrayNode list = stampMapper.createArrayNode();
        stamps.forEach(stamp -> list.add(toNode(stamp)));

        return list.toString();
    }

    /** Decodes stamps of the given class. */
    public <S extends Stamp> List<S> decode(Class<S> stampClass, String encoded) {
        JsonNode list;
        try {
            list = stampMapper.readTree(encoded);
        } catch (JsonProcessingException e) {
            throw new MessageDecodingFailedException("Could not decode stamp: " + e.getOriginalMessage(), e);
        }
        if (list == null || !list.isArray() || list.isEmpty()) {
            throw new MessageDecodingFailedException("Could not decode stamp: " + INVALID.formatted(stampClass.getName()), null);
        }
        List<S> stamps = new ArrayList<>();
        for (JsonNode node : list) {
            stamps.add(fromNode(stampClass, node));
        }

        return stamps;
    }

    /** Finds the class of a stamp received from a transport, without initializing it. */
    public <S extends Stamp> Class<? extends S> loadClass(String name, Class<S> type) {
        try {
            Class<?> stampClass = Class.forName(name, false, classLoader);
            if (type.isAssignableFrom(stampClass) && !stampClass.isInterface()) {
                return stampClass.asSubclass(type);
            }
        } catch (ClassNotFoundException | LinkageError e) {
            throw new MessageDecodingFailedException("Could not decode stamp: class \"%s\" does not exist.".formatted(name), e);
        }
        throw new MessageDecodingFailedException("Could not decode stamp: \"%s\" is not a \"%s\".".formatted(name, type.getName()), null);
    }

    private JsonNode toNode(Stamp stamp) {
        if (stamp instanceof ChainStamp chain) {
            ObjectNode node = stampMapper.createObjectNode();
            ArrayNode messages = node.putArray("messages");
            chain.messages().forEach(message -> messages.add(messageToNode(message)));

            return node;
        }
        if (stamp instanceof DispatchOnFailureStamp onFailure) {
            return messageToNode(onFailure.message());
        }
        if (stamp instanceof FailedMessageStamp failed) {
            return messageToNode(failed.message());
        }
        try {
            return stampMapper.valueToTree(stamp);
        } catch (IllegalArgumentException e) {
            throw new LogicException("The \"%s\" stamp cannot be encoded: make it serializable by Jackson, or implement NonSendableStamp.".formatted(stamp.getClass().getName()), e);
        }
    }

    private <S extends Stamp> S fromNode(Class<S> stampClass, JsonNode node) {
        if (stampClass == ChainStamp.class) {
            List<Object> messages = new ArrayList<>();
            node.path("messages").forEach(message -> messages.add(messageFromNode(message, stampClass)));
            if (messages.isEmpty()) {
                throw new MessageDecodingFailedException(INVALID.formatted(stampClass.getName()), null);
            }

            return stampClass.cast(new ChainStamp(messages));
        }
        if (stampClass == DispatchOnFailureStamp.class) {
            return stampClass.cast(new DispatchOnFailureStamp(messageFromNode(node, stampClass)));
        }
        if (stampClass == FailedMessageStamp.class) {
            return stampClass.cast(new FailedMessageStamp(messageFromNode(node, stampClass)));
        }

        return convert(stampMapper, node, stampClass, "Could not decode stamp");
    }

    private ObjectNode messageToNode(Object messageOrEnvelope) {
        Envelope envelope = Envelope.wrap(messageOrEnvelope).withoutStampsOfType(NonSendableStamp.class);
        Object message = envelope.getMessage();
        ObjectNode node = stampMapper.createObjectNode();
        if (message instanceof MessageDecodingFailedException failure) {
            node.put("type", MessageDecodingFailedException.class.getName());
            ObjectNode content = node.putObject("message").put("error", failure.getMessage()).put("body", failure.getEncodedEnvelope().body());
            content.set("headers", stampMapper.valueToTree(failure.getEncodedEnvelope().headers()));
        } else {
            node.put("type", messageTypes.nameOf(message.getClass()));
            node.set("message", messageMapper.valueToTree(message));
        }
        ArrayNode stamps = node.putArray("stamps");
        envelope.allStamps().forEach(stamp -> stamps.addObject().put("type", stamp.getClass().getName()).set("stamp", toNode(stamp)));

        return node;
    }

    private Object messageFromNode(JsonNode node, Class<?> stampClass) {
        if (!node.path("type").isTextual() || !node.has("message")) {
            throw new MessageDecodingFailedException(INVALID.formatted(stampClass.getName()), null);
        }
        List<Stamp> stamps = new ArrayList<>();
        for (JsonNode stamp : node.path("stamps")) {
            if (!stamp.path("type").isTextual() || !stamp.has("stamp")) {
                throw new MessageDecodingFailedException(INVALID.formatted(stampClass.getName()), null);
            }
            Class<? extends Stamp> type = loadClass(stamp.get("type").textValue(), Stamp.class);
            // encoding strips these stamps, so they never come from a transport
            if (!NonSendableStamp.class.isAssignableFrom(type)) {
                stamps.add(fromNode(type, stamp.get("stamp")));
            }
        }
        String type = node.get("type").textValue();
        JsonNode content = node.get("message");
        Object message;
        if (type.equals(MessageDecodingFailedException.class.getName())) {
            Map<String, String> headers = new LinkedHashMap<>();
            content.path("headers").fields().forEachRemaining(header -> headers.put(header.getKey(), header.getValue().asText()));
            message = new MessageDecodingFailedException(content.path("error").asText(), null, new EncodedEnvelope(content.path("body").asText(), headers));
        } else {
            message = convert(messageMapper, content, messageTypes.classOf(type), "Could not decode message");
        }

        return stamps.isEmpty() ? message : new Envelope(message, stamps);
    }

    private static <T> T convert(ObjectMapper mapper, JsonNode node, Class<T> type, String error) {
        try {
            T value = mapper.treeToValue(node, type);
            if (value != null) {
                return value;
            }
        } catch (JsonProcessingException | RuntimeException e) {
            throw new MessageDecodingFailedException(error + ": " + e.getMessage(), e);
        }
        throw new MessageDecodingFailedException(error + ": " + INVALID.formatted(type.getName()), null);
    }
}
