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

import java.util.Map;

/**
 * Marks a message stored in an outbox transport with the name of the transport it must be forwarded to.
 *
 * @param senderStamps the {@link SenderStamp}s of the message, encoded by class name
 */
public record OutboxStamp(String transportName, Map<String, String> senderStamps) implements Stamp {
}
