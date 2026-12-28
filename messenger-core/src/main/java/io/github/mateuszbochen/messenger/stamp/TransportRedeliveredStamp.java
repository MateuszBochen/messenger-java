/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.stamp;

/**
 * Added by a receiver when its broker tells that it delivered the message before.
 *
 * <p>Brokers such as AMQP ones do so when a message was neither acknowledged nor rejected, see {@code RejectRedeliveredMessageMiddleware}.
 */
public record TransportRedeliveredStamp() implements NonSendableStamp {
}
