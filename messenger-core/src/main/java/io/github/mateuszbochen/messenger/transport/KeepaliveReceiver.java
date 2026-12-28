/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.transport;

import io.github.mateuszbochen.messenger.Envelope;

import java.time.Duration;

/**
 * Used when a transport delivers a message again unless it knows that the message is still being processed.
 *
 * <p>The worker calls {@link #keepalive} from another thread than the one that uses the receiver.
 */
public interface KeepaliveReceiver extends Receiver {

    /** @param duration the minimum duration the message should be kept alive, or null */
    void keepalive(Envelope envelope, Duration duration);
}
