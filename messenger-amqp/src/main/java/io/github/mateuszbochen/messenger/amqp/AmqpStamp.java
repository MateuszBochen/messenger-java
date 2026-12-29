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

import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import io.github.mateuszbochen.messenger.stamp.SenderStamp;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Tells how to publish a message.
 *
 * @param routingKey the routing key, or null for the {@code default_publish_routing_key} of the exchange
 * @param attributes the AMQP properties of the message: {@code content_type}, {@code content_encoding}, {@code headers} (a map),
 *                   {@code delivery_mode}, {@code priority}, {@code correlation_id}, {@code reply_to}, {@code expiration},
 *                   {@code message_id}, {@code timestamp} (in seconds), {@code type}, {@code user_id} and {@code app_id}
 */
public record AmqpStamp(String routingKey, Map<String, Object> attributes) implements SenderStamp {

    private static final Set<String> ATTRIBUTES = Set.of("content_type", "content_encoding", "headers", "delivery_mode", "priority", "correlation_id",
        "reply_to", "expiration", "message_id", "timestamp", "type", "user_id", "app_id");

    public AmqpStamp {
        attributes = attributes == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
        for (String name : attributes.keySet()) {
            if (!ATTRIBUTES.contains(name)) {
                throw new InvalidArgumentException("Unknown AMQP attribute \"%s\".".formatted(name));
            }
        }
    }

    public AmqpStamp(String routingKey) {
        this(routingKey, Map.of());
    }

    public static AmqpStamp withAttributes(Map<String, Object> attributes) {
        return new AmqpStamp(null, attributes);
    }
}
