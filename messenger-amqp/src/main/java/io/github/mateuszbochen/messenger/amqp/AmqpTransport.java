/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.amqp;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.transport.BatchSender;
import io.github.mateuszbochen.messenger.transport.CloseableTransport;
import io.github.mateuszbochen.messenger.transport.MessageCountAware;
import io.github.mateuszbochen.messenger.transport.QueueReceiver;
import io.github.mateuszbochen.messenger.transport.SetupableTransport;
import io.github.mateuszbochen.messenger.transport.Transport;
import io.github.mateuszbochen.messenger.transport.serialization.MessageSerializer;

import java.util.List;
import java.util.Map;

/**
 * Sends and receives messages through an AMQP 0-9-1 broker such as RabbitMQ.
 *
 * <p>It connects on first use, and again after {@link #close()}. Threads can share it: each one publishes on a channel of its own.
 */
public final class AmqpTransport implements Transport, QueueReceiver, BatchSender, SetupableTransport, CloseableTransport, MessageCountAware {

    private final AmqpConnection connection;
    private final AmqpReceiver receiver;
    private final AmqpSender sender;

    AmqpTransport(AmqpConnection connection, MessageSerializer serializer) {
        this.connection = connection;
        this.receiver = new AmqpReceiver(connection, serializer);
        this.sender = new AmqpSender(connection, serializer);
    }

    @Override
    public Iterable<Envelope> get(int fetchSize) {
        return receiver.getFromQueues(connection.getQueueNames(), fetchSize);
    }

    @Override
    public Iterable<Envelope> getFromQueues(List<String> queueNames, int fetchSize) {
        return receiver.getFromQueues(queueNames, fetchSize);
    }

    @Override
    public void ack(Envelope envelope) {
        receiver.ack(envelope);
    }

    @Override
    public void reject(Envelope envelope) {
        receiver.reject(envelope);
    }

    @Override
    public Envelope send(Envelope envelope) {
        return sender.send(envelope);
    }

    @Override
    public Map<Integer, Envelope> sendBatch(Map<Integer, Envelope> envelopes) {
        return sender.sendBatch(envelopes);
    }

    /** Creates the exchanges and the queues. */
    @Override
    public void setup() {
        connection.setup();
    }

    /** Returns the number of messages that are ready in the queues. Delayed messages and the ones being handled are not counted. */
    @Override
    public int getMessageCount() {
        return connection.countMessages();
    }

    /** Closes the connection. The messages that were received but not acknowledged are delivered again. */
    @Override
    public void close() {
        connection.close();
    }

    AmqpConnection getConnection() {
        return connection;
    }
}
