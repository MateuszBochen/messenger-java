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

import java.util.List;

/** Some transports may have multiple queues. This interface is used to read from only some queues. */
public interface QueueReceiver extends Receiver {

    /** Gets messages from the specified queues instead of consuming from all queues. */
    Iterable<Envelope> getFromQueues(List<String> queueNames, int fetchSize);
}
