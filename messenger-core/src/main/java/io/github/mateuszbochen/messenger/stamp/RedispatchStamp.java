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
 * Makes a worker send the message it received to its senders instead of handling it.
 *
 * <p>Transports that yield messages created in the same process, like a scheduler, add this stamp together with
 * {@link TrustStamp#trusted()}: a worker forwards only the envelopes that are trusted.
 */
public record RedispatchStamp() implements NonSendableStamp {
}
