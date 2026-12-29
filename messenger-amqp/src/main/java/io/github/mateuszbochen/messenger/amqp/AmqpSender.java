/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.amqp;

import com.rabbitmq.client.AMQP;
import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.exception.BatchSendFailedException;
import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import io.github.mateuszbochen.messenger.exception.TransportException;
import io.github.mateuszbochen.messenger.stamp.CorrelationStamp;
import io.github.mateuszbochen.messenger.stamp.DelayStamp;
import io.github.mateuszbochen.messenger.stamp.MessageIdStamp;
import io.github.mateuszbochen.messenger.stamp.RedeliveryStamp;
import io.github.mateuszbochen.messenger.stamp.SentToFailureTransportStamp;
import io.github.mateuszbochen.messenger.stamp.TransportMessageIdStamp;
import io.github.mateuszbochen.messenger.transport.serialization.EncodedEnvelope;
import io.github.mateuszbochen.messenger.transport.serialization.MessageSerializer;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;

/** Publishes messages, with the AMQP properties that their stamps ask for. */
final class AmqpSender {

    private static final int MAX_ID_LENGTH = 255;
    private static final int PERSISTENT = 2;

    private final AmqpConnection connection;
    private final MessageSerializer serializer;

    AmqpSender(AmqpConnection connection, MessageSerializer serializer) {
        this.connection = connection;
        this.serializer = serializer;
    }

    Envelope send(Envelope envelope) {
        Prepared prepared = prepare(envelope);
        Map<Integer, TransportException> failures = connection.publish(Map.of(0, prepared.message()));
        if (!failures.isEmpty()) {
            throw failures.get(0);
        }

        return prepared.envelope();
    }

    Map<Integer, Envelope> sendBatch(Map<Integer, Envelope> envelopes) {
        Map<Integer, Envelope> sent = new LinkedHashMap<>();
        Map<Integer, AmqpMessage> messages = new LinkedHashMap<>();
        envelopes.forEach((key, envelope) -> {
            Prepared prepared = prepare(envelope);
            sent.put(key, prepared.envelope());
            messages.put(key, prepared.message());
        });
        if (messages.isEmpty()) {
            return sent;
        }
        Map<Integer, TransportException> failures = connection.publish(messages);
        if (!failures.isEmpty()) {
            sent.keySet().removeAll(failures.keySet());
            throw new BatchSendFailedException(sent, failures);
        }

        return sent;
    }

    private record Prepared(Envelope envelope, AmqpMessage message) {
    }

    private Prepared prepare(Envelope envelope) {
        EncodedEnvelope encoded = serializer.encode(envelope);
        Map<String, Object> headers = new LinkedHashMap<>(encoded.headers());
        AmqpStamp stamp = envelope.last(AmqpStamp.class);
        Map<String, Object> attributes = new LinkedHashMap<>(stamp == null ? Map.of() : stamp.attributes());
        String routingKey = stamp == null ? null : stamp.routingKey();

        Object contentType = headers.remove("Content-Type");
        if (contentType != null) {
            attributes.putIfAbsent("content_type", contentType);
        }
        AmqpPriorityStamp priority = envelope.last(AmqpPriorityStamp.class);
        if (priority != null) {
            attributes.put("priority", priority.priority());
        }
        MessageIdStamp messageId = envelope.last(MessageIdStamp.class);
        if (messageId != null && isValidId(messageId.id())) {
            attributes.putIfAbsent("message_id", messageId.id());
        }
        CorrelationStamp correlation = envelope.last(CorrelationStamp.class);
        if (correlation != null && isValidId(correlation.id())) {
            attributes.putIfAbsent("correlation_id", correlation.id());
        }
        if (attributes.get("message_id") != null) {
            envelope = envelope.with(new TransportMessageIdStamp(attributes.get("message_id")));
        }

        boolean isRetry = false;
        AmqpReceivedStamp received = envelope.last(AmqpReceivedStamp.class);
        if (received != null) {
            boolean isSameTransport = connection.getQueueNames().contains(received.getQueueName());
            isRetry = isSameTransport && envelope.has(RedeliveryStamp.class) && !envelope.has(SentToFailureTransportStamp.class);
            copyReceivedAttributes(received.getProperties(), attributes, isSameTransport);
            if (isRetry) {
                routingKey = received.getQueueName();
            } else if (isSameTransport && routingKey == null) {
                routingKey = received.getRoutingKey();
            }
        }
        DelayStamp delay = envelope.last(DelayStamp.class);

        return new Prepared(envelope, new AmqpMessage(encoded.body().getBytes(StandardCharsets.UTF_8), toProperties(attributes, headers),
            delay == null ? 0 : delay.delay(), routingKey, isRetry));
    }

    /** Keeps the properties of a received message that is sent again, except its user id: the broker only accepts the user of the connection. */
    private static void copyReceivedAttributes(AMQP.BasicProperties properties, Map<String, Object> attributes, boolean isSameTransport) {
        if (properties.getHeaders() != null && !attributes.containsKey("headers")) {
            Map<String, Object> headers = new LinkedHashMap<>(properties.getHeaders());
            headers.keySet().removeIf(AmqpSender::isNotCopied);
            attributes.put("headers", headers);
        }
        Map<String, Object> received = new LinkedHashMap<>();
        received.put("content_type", properties.getContentType());
        received.put("content_encoding", properties.getContentEncoding());
        received.put("delivery_mode", properties.getDeliveryMode());
        received.put("priority", properties.getPriority());
        received.put("timestamp", properties.getTimestamp() == null ? null : properties.getTimestamp().getTime() / 1000);
        received.put("app_id", properties.getAppId());
        received.put("message_id", properties.getMessageId());
        // the expiration was meant for the queues of the transport that received the message
        received.put("expiration", isSameTransport ? properties.getExpiration() : null);
        received.put("type", properties.getType());
        received.put("reply_to", properties.getReplyTo());
        received.put("correlation_id", properties.getCorrelationId());
        received.forEach((name, value) -> {
            if (value != null) {
                attributes.putIfAbsent(name, value);
            }
        });
    }

    /**
     * The broker also routes a message to the routing keys of its CC header, and adds headers of its own about deliveries. The stamps are encoded
     * again by the serializer: copying them would bring back the ones removed from the envelope.
     */
    private static boolean isNotCopied(String header) {
        return header.equals("CC") || header.startsWith("X-Message-Stamp-") || header.equals("x-death") || header.startsWith("x-first-death-")
            || header.startsWith("x-last-death-") || header.equals("x-delivery-count") || header.equals("x-acquired-count");
    }

    private static boolean isValidId(String id) {
        return id != null && !id.isEmpty() && id.getBytes(StandardCharsets.UTF_8).length <= MAX_ID_LENGTH;
    }

    private static AMQP.BasicProperties toProperties(Map<String, Object> attributes, Map<String, Object> encodedHeaders) {
        Map<String, Object> headers = new LinkedHashMap<>();
        if (attributes.get("headers") instanceof Map<?, ?> custom) {
            custom.forEach((name, value) -> headers.put(String.valueOf(name), value));
        }
        headers.putAll(encodedHeaders);

        Integer deliveryMode = getInteger(attributes, "delivery_mode");
        Object timestamp = attributes.get("timestamp");

        return new AMQP.BasicProperties.Builder()
            .headers(headers)
            .contentType(getString(attributes, "content_type"))
            .contentEncoding(getString(attributes, "content_encoding"))
            .deliveryMode(deliveryMode == null ? PERSISTENT : deliveryMode)
            .priority(getInteger(attributes, "priority"))
            .correlationId(getString(attributes, "correlation_id"))
            .replyTo(getString(attributes, "reply_to"))
            .expiration(getString(attributes, "expiration"))
            .messageId(getString(attributes, "message_id"))
            .timestamp(timestamp instanceof Number seconds ? new Date(seconds.longValue() * 1000) : new Date())
            .type(getString(attributes, "type"))
            .userId(getString(attributes, "user_id"))
            .appId(getString(attributes, "app_id"))
            .build();
    }

    private static String getString(Map<String, Object> attributes, String name) {
        Object value = attributes.get(name);

        return value == null ? null : value.toString();
    }

    private static Integer getInteger(Map<String, Object> attributes, String name) {
        Object value = attributes.get(name);
        if (value == null || value instanceof Number) {
            return value == null ? null : ((Number) value).intValue();
        }
        throw new InvalidArgumentException("The AMQP attribute \"%s\" must be a number.".formatted(name));
    }
}
