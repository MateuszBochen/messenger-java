/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger;

import io.github.mateuszbochen.messenger.exception.BatchSendFailedException;
import io.github.mateuszbochen.messenger.stamp.Stamp;
import io.github.mateuszbochen.messenger.transport.BatchCollector;

import java.util.List;
import java.util.function.Consumer;

/**
 * Dispatches messages on a bus and sends them to their transports in batches.
 *
 * <p>Each message goes through the middleware of the bus on its own, but sending it is deferred until all the messages went through.
 * Messages are grouped by sender, preserving the sender order of each message. Senders implementing {@code BatchSender} receive each
 * group in a batch, the others send the messages one by one.
 */
public final class BatchDispatcher {

    private final MessageBus bus;

    public BatchDispatcher(MessageBus bus) {
        this.bus = bus;
    }

    /**
     * When a message fails to go through the bus, its exception is thrown and none of the messages is sent.
     *
     * @param messages the messages or the messages pre-wrapped in envelopes
     * @param stamps   stamps added to every message
     *
     * @return the envelopes, in the order of the messages
     *
     * @throws BatchSendFailedException when some messages could not be sent, to tell which ones were
     */
    public List<Envelope> dispatch(Iterable<?> messages, Stamp... stamps) {
        return run(batchBus -> messages.forEach(message -> batchBus.dispatch(message, stamps)));
    }

    /**
     * Calls the callback with a bus whose messages are sent in a batch once the callback returns.
     *
     * <p>The bus returns the envelopes before they are sent, so they carry no {@code TransportMessageIdStamp} yet.
     * When the callback throws, none of the messages is sent. Once the callback returned, the bus sends its messages right away.
     * The bus given to the callback must only be used by the calling thread while the callback runs.
     *
     * @return the envelopes, in the order the callback dispatched them
     *
     * @throws BatchSendFailedException when some messages could not be sent, to tell which ones were
     */
    public List<Envelope> run(Consumer<MessageBus> callback) {
        BatchCollector collector = new BatchCollector(bus);
        try {
            callback.accept(collector);
        } catch (Throwable e) {
            collector.abort();
            throw e;
        } finally {
            // a message that reaches its senders later, like one queued by DispatchAfterCurrentBusMiddleware, is sent on its own
            collector.close();
        }

        return collector.flush();
    }
}
