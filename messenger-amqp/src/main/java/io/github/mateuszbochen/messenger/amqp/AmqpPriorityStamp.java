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

import io.github.mateuszbochen.messenger.stamp.Stamp;

/**
 * Sets the priority of a message.
 *
 * <p>The broker only honours it for the queues declared with the {@code x-max-priority} argument.
 */
public record AmqpPriorityStamp(int priority) implements Stamp {
}
