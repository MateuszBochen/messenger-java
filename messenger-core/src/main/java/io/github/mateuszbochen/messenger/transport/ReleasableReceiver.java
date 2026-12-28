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

/**
 * Used when a receiver can make a message it delivered available again without waiting for a timeout on the transport's side.
 *
 * <p>The worker reads all the messages that a call to {@code get()} returns before it handles the first of them, so that it knows which ones
 * to release when it stops.
 */
public interface ReleasableReceiver extends Receiver {

    /** Makes a message returned by {@code get()} available to the receivers again, as if it had not been delivered. */
    void release(Envelope envelope);
}
