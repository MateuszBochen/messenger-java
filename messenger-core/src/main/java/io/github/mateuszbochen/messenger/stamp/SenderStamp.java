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
 * A stamp that tells a sender how to send the message.
 *
 * <p>Like any non-sendable stamp, it does not reach the receiving side, but an outbox stores it with the message so that the sender
 * gets it when the message is forwarded.
 */
public interface SenderStamp extends NonSendableStamp {
}
