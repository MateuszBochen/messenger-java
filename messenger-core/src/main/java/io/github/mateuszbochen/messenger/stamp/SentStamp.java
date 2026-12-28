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
 * Marks a message sent by the {@code SendMessageMiddleware}.
 *
 * @param senderClass the class name of the sender
 * @param senderAlias the name of the transport, or null
 */
public record SentStamp(String senderClass, String senderAlias) implements NonSendableStamp {
}
