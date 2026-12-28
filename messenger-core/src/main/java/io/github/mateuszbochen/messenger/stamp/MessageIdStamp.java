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
 * Identifies the message itself, as opposed to {@link TransportMessageIdStamp} which identifies one delivery in one transport.
 *
 * <p>The same message keeps the same id across retries, through the failure transport and when it is replayed.
 */
public record MessageIdStamp(String id) implements Stamp {
}
