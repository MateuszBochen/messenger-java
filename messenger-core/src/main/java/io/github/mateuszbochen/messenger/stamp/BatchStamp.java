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

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.event.EventDispatcher;
import io.github.mateuszbochen.messenger.transport.BatchCollector;
import io.github.mateuszbochen.messenger.transport.Sender;

import java.util.Map;
import java.util.function.Consumer;

/** Internal: defers sending a message until all the messages of its batch went through the bus. */
public final class BatchStamp implements NonSendableStamp {

    private final BatchCollector collector;
    private final int id;

    public BatchStamp(BatchCollector collector, int id) {
        this.collector = collector;
        this.id = id;
    }

    /** @return whether sending is deferred, which is not the case anymore once the batch is over */
    public boolean defer(Envelope envelope, Map<String, Sender> senders, EventDispatcher eventDispatcher) {
        return collector.defer(id, envelope, senders, eventDispatcher);
    }

    /**
     * Registers what to do when the message is deferred but not sent in the end.
     *
     * @param callback gets the exception thrown while sending the message, or null when the batch was dropped before
     */
    public void onFailure(Consumer<Throwable> callback) {
        collector.onFailure(id, callback);
    }
}
