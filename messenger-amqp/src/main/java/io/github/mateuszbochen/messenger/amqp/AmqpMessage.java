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

/**
 * A message to publish.
 *
 * @param delay      how long to hold the message, in milliseconds
 * @param routingKey the routing key, or null for the default one
 * @param isRetry    whether the routing key is the name of the only queue to send the message to
 */
record AmqpMessage(byte[] body, AMQP.BasicProperties properties, long delay, String routingKey, boolean isRetry) {
}
