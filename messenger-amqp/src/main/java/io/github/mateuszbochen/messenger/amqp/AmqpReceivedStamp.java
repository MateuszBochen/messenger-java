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
import com.rabbitmq.client.Channel;
import io.github.mateuszbochen.messenger.stamp.NonSendableStamp;

/** Applied when a message is received from an AMQP broker. */
public final class AmqpReceivedStamp implements NonSendableStamp {

    private final String queueName;
    private final com.rabbitmq.client.Envelope delivery;
    private final AMQP.BasicProperties properties;
    private final Channel channel;

    /** @param channel the channel that delivered the message, the only one that can acknowledge it */
    AmqpReceivedStamp(String queueName, com.rabbitmq.client.Envelope delivery, AMQP.BasicProperties properties, Channel channel) {
        this.queueName = queueName;
        this.delivery = delivery;
        this.properties = properties;
        this.channel = channel;
    }

    public String getQueueName() {
        return queueName;
    }

    public String getExchange() {
        return delivery.getExchange();
    }

    public String getRoutingKey() {
        return delivery.getRoutingKey();
    }

    public AMQP.BasicProperties getProperties() {
        return properties;
    }

    boolean isRedelivered() {
        return delivery.isRedeliver();
    }

    long getDeliveryTag() {
        return delivery.getDeliveryTag();
    }

    Channel getChannel() {
        return channel;
    }
}
