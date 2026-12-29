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

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.ConfirmListener;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import com.rabbitmq.client.GetResponse;
import com.rabbitmq.client.ShutdownSignalException;
import io.github.mateuszbochen.messenger.exception.TransportException;
import io.github.mateuszbochen.messenger.util.Throwables;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The connection to the broker: it creates the exchanges and the queues, publishes, and receives.
 *
 * <p>Delayed messages wait in queues of their own, whose time to live is the delay, and which give the messages back to the exchange. Retries
 * wait the same way, but go back to the queue they came from only.
 *
 * <p>The client does not recover its connections by itself: a broken one is replaced on the next use, as the messages it delivered can only be
 * acknowledged through it.
 */
final class AmqpConnection {

    record Received(AmqpReceivedStamp stamp, byte[] body) {
    }

    private interface Action<T> {
        T run(Channel channel) throws IOException;
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(AmqpConnection.class);
    private static final int MAX_PUBLISH_RETRIES = 3;
    private static final int MAX_IDLE_PUBLISHERS = 16;
    private static final int CLOSE_TIMEOUT = 5000;
    private static final long DELAY_QUEUE_LEASE = 10_000;
    private static final long ONE_DAY = Duration.ofDays(1).toMillis();

    private final AmqpOptions options;
    private final Object setupLock = new Object();
    private volatile boolean isSetUp;
    private volatile boolean isDelaySetUp;

    /** Guarded by this. */
    private Connection connection;
    /** A channel must not be used by two threads at once, so each publication borrows one. */
    private final Deque<Channel> idlePublishers = new ConcurrentLinkedDeque<>();

    private final Object receiveLock = new Object();
    /** The fields below belong to the channel that receives, and are guarded by the lock above. */
    private Channel receiving;
    private Set<String> consumedQueues = Set.of();
    private BlockingQueue<Received> pushed = new LinkedBlockingQueue<>();
    private int appliedPrefetchCount;

    AmqpConnection(AmqpOptions options) {
        this.options = options;
        this.isSetUp = !options.autoSetup();
        this.isDelaySetUp = !options.autoSetup();
    }

    List<String> getQueueNames() {
        return List.copyOf(options.queues().keySet());
    }

    /** Tells whether the broker pushes the messages. */
    boolean isConsuming() {
        return options.prefetchCount() > 0;
    }

    void setup() {
        withNewChannel(channel -> {
            synchronized (setupLock) {
                declareExchangeAndQueues(channel);
                declareDelayExchange(channel);
            }

            return null;
        });
    }

    int countMessages() {
        return withNewChannel(channel -> {
            int count = 0;
            for (Map.Entry<String, AmqpOptions.Queue> queue : options.queues().entrySet()) {
                count += declareQueue(channel, queue.getKey(), queue.getValue());
            }

            return count;
        });
    }

    /**
     * Publishes the messages, and waits for the broker to confirm all of them at once.
     *
     * @return why some messages may not have been published, by the key of the messages
     */
    Map<Integer, TransportException> publish(Map<Integer, AmqpMessage> messages) {
        Map<Integer, AmqpMessage> remaining = new LinkedHashMap<>(messages);
        Map<Integer, TransportException> failures = new LinkedHashMap<>();
        for (int retries = 0; ; retries++) {
            Channel channel = null;
            boolean isReusable = false;
            TransportException failure;
            try {
                channel = borrowPublisher();
                setUpOnce(channel);
                publishAll(channel, remaining, failures);
                isReusable = true;

                return failures;
            } catch (IOException | ShutdownSignalException e) {
                // what was not confirmed is published again, on another connection
                if (retries < MAX_PUBLISH_RETRIES && isConnectionLost(e)) {
                    LOGGER.debug("The AMQP connection was lost while publishing, trying again.", e);
                    continue;
                }
                failure = toTransportException(e);
            } catch (TimeoutException e) {
                failure = new TransportException("The AMQP broker did not confirm the message within %s ms.".formatted(options.confirmTimeout().toMillis()), e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                failure = new TransportException("Interrupted while waiting for the AMQP broker to confirm the message.", e);
            } catch (TransportException e) {
                failure = e;
            } finally {
                returnPublisher(channel, isReusable);
            }
            for (Integer key : remaining.keySet()) {
                failures.put(key, failure);
            }

            return failures;
        }
    }

    /** Asks a queue for a message, or returns null when it is empty. */
    Received get(String queueName) {
        synchronized (receiveLock) {
            return receive(channel -> {
                GetResponse response = channel.basicGet(queueName, false);

                return response == null ? null : new Received(new AmqpReceivedStamp(queueName, response.getEnvelope(), response.getProps(), channel), response.getBody());
            });
        }
    }

    /** Waits for a message that the broker pushes, and returns it with the ones that already arrived. */
    List<Received> consume(List<String> queueNames, int fetchSize) {
        if (queueNames.isEmpty()) {
            return List.of();
        }
        BlockingQueue<Received> source;
        synchronized (receiveLock) {
            source = receive(channel -> {
                subscribe(channel, queueNames, fetchSize);

                return pushed;
            });
        }

        List<Received> messages = new ArrayList<>();
        try {
            Received first = source.poll(options.readTimeout().toMillis(), TimeUnit.MILLISECONDS);
            if (first != null) {
                messages.add(first);
                source.drainTo(messages, fetchSize - 1);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        // the broker delivers the messages of a closed channel again
        messages.removeIf(message -> !message.stamp().getChannel().isOpen());

        return messages;
    }

    void ack(AmqpReceivedStamp stamp) {
        settle(stamp, "acknowledged", channel -> {
            channel.basicAck(stamp.getDeliveryTag(), false);

            return null;
        });
    }

    void reject(AmqpReceivedStamp stamp) {
        settle(stamp, "rejected", channel -> {
            channel.basicReject(stamp.getDeliveryTag(), false);

            return null;
        });
    }

    void close() {
        Connection closed;
        synchronized (this) {
            closed = connection;
            connection = null;
        }
        idlePublishers.clear();
        if (closed != null) {
            closed.abort(CLOSE_TIMEOUT);
        }
    }

    /** Lets tests lose the connection without the transport being told. */
    synchronized void breakConnection() {
        connection.abort();
    }

    private synchronized Connection connect() {
        if (connection == null || !connection.isOpen()) {
            idlePublishers.clear();
            try {
                connection = createFactory().newConnection(options.connectionName());
            } catch (IOException | TimeoutException e) {
                throw new TransportException("Could not connect to the AMQP server at %s:%d, please verify the DSN: %s".formatted(options.host(), options.port(), findSignal(e) == null ? e : describe(e)), e);
            }
        }

        return connection;
    }

    private ConnectionFactory createFactory() {
        ConnectionFactory factory = new ConnectionFactory();
        factory.setHost(options.host());
        factory.setPort(options.port());
        factory.setVirtualHost(options.vhost());
        if (options.login() != null) {
            factory.setUsername(options.login());
        }
        if (options.password() != null) {
            factory.setPassword(options.password());
        }
        if (options.tls() != null) {
            factory.useSslProtocol(options.tls().createContext());
            if (options.tls().verify()) {
                factory.enableHostnameVerification();
            }
        }
        if (options.connectTimeout() != null) {
            factory.setConnectionTimeout((int) options.connectTimeout().toMillis());
        }
        if (options.rpcTimeout() != null) {
            factory.setChannelRpcTimeout((int) options.rpcTimeout().toMillis());
        }
        if (options.heartbeat() != null) {
            factory.setRequestedHeartbeat(options.heartbeat());
        }
        if (options.frameMax() != null) {
            factory.setRequestedFrameMax(options.frameMax());
        }
        if (options.channelMax() != null) {
            factory.setRequestedChannelMax(options.channelMax());
        }
        factory.setAutomaticRecoveryEnabled(false);
        // an application that forgets to close the transport can still end
        factory.setThreadFactory(task -> {
            Thread thread = new Thread(task, "messenger-amqp");
            thread.setDaemon(true);

            return thread;
        });

        return factory;
    }

    private Channel openChannel() throws IOException {
        Channel channel = connect().createChannel();
        if (channel == null) {
            throw new TransportException("The AMQP connection has no channel left.");
        }

        return channel;
    }

    private Channel borrowPublisher() throws IOException {
        Channel channel;
        while ((channel = idlePublishers.pollFirst()) != null) {
            if (channel.isOpen()) {
                return channel;
            }
        }
        channel = openChannel();
        if (options.confirmTimeout() != null) {
            channel.confirmSelect();
        }

        return channel;
    }

    private void returnPublisher(Channel channel, boolean isReusable) {
        if (channel == null || !channel.isOpen()) {
            return;
        }
        if (isReusable && idlePublishers.size() < MAX_IDLE_PUBLISHERS) {
            idlePublishers.addFirst(channel);
        } else {
            closeQuietly(channel);
        }
    }

    private void publishAll(Channel channel, Map<Integer, AmqpMessage> remaining, Map<Integer, TransportException> failures) throws IOException, TimeoutException, InterruptedException {
        if (options.confirmTimeout() == null) {
            for (Iterator<AmqpMessage> messages = remaining.values().iterator(); messages.hasNext(); ) {
                publish(channel, messages.next());
                messages.remove();
            }

            return;
        }

        // the broker confirms messages by their number on the channel, possibly out of order or several at once
        NavigableMap<Long, Integer> pending = new ConcurrentSkipListMap<>();
        Set<Integer> confirmed = ConcurrentHashMap.newKeySet();
        Set<Integer> refused = ConcurrentHashMap.newKeySet();
        ConfirmListener listener = channel.addConfirmListener(
            (number, multiple) -> settle(pending, number, multiple, confirmed),
            (number, multiple) -> settle(pending, number, multiple, refused));
        try {
            for (Map.Entry<Integer, AmqpMessage> message : remaining.entrySet()) {
                // declaring a delay queue does not take a number
                prepare(channel, message.getValue());
                pending.put(channel.getNextPublishSeqNo(), message.getKey());
                publish(channel, message.getValue());
            }
            channel.waitForConfirms(options.confirmTimeout().toMillis());
        } finally {
            channel.removeConfirmListener(listener);
            for (Integer key : refused) {
                failures.put(key, new TransportException("The AMQP broker refused the message (nack)."));
            }
            remaining.keySet().removeAll(confirmed);
            remaining.keySet().removeAll(refused);
        }
    }

    private static void settle(NavigableMap<Long, Integer> pending, long number, boolean multiple, Set<Integer> settled) {
        Map<Long, Integer> numbers = multiple ? pending.headMap(number, true) : pending.subMap(number, true, number, true);
        settled.addAll(numbers.values());
        numbers.clear();
    }

    private void prepare(Channel channel, AmqpMessage message) throws IOException {
        if (message.delay() <= 0) {
            return;
        }
        if (!isDelaySetUp) {
            synchronized (setupLock) {
                if (!isDelaySetUp) {
                    declareDelayExchange(channel);
                }
            }
        }
        // the name of the queue depends on the delay, so it cannot be created in advance
        long delay = roundDelay(message.delay());
        String name = getDelayQueueName(delay, message);
        channel.queueDeclare(name, true, false, false, getDelayQueueArguments(delay, message));
        channel.queueBind(name, options.delay().exchangeName(), name);
    }

    private void publish(Channel channel, AmqpMessage message) throws IOException {
        if (message.delay() > 0) {
            if (options.confirmTimeout() == null) {
                prepare(channel, message);
            }
            // an expiration shorter than the delay would release the message early
            channel.basicPublish(options.delay().exchangeName(), getDelayQueueName(roundDelay(message.delay()), message),
                message.properties().builder().expiration(null).build(), message.body());

            return;
        }
        // the default exchange routes a message to the queue named by its routing key
        channel.basicPublish(message.isRetry() ? "" : options.exchange().name(), getRoutingKey(message), message.properties(), message.body());
    }

    private String getRoutingKey(AmqpMessage message) {
        String routingKey = message.routingKey() == null ? options.exchange().defaultPublishRoutingKey() : message.routingKey();

        return routingKey == null ? "" : routingKey;
    }

    /** Each distinct delay needs its own queue: rounding bounds how many of them randomized delays create. */
    private long roundDelay(long delay) {
        long granularity = options.delay().granularity();
        if (granularity == 0) {
            granularity = 1;
            for (long rest = delay; rest >= 100; rest /= 10) {
                granularity *= 10;
            }
        }

        return Math.floorDiv(delay + granularity - 1, granularity) * granularity;
    }

    private String getDelayQueueName(long delay, AmqpMessage message) {
        String name = options.delay().queueNamePattern()
            .replace("%delay%", String.valueOf(delay))
            .replace("%exchange_name%", options.exchange().name())
            .replace("%routing_key%", getRoutingKey(message));

        return name + (message.isRetry() ? "_retry" : "_delay") + (options.delay().dailyQueues() ? "_" + LocalDate.now() : "");
    }

    private Map<String, Object> getDelayQueueArguments(long delay, AmqpMessage message) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("x-message-ttl", delay);
        // the broker deletes the queue once it is not used anymore; declaring it again for another message renews its lease,
        // which quorum queues do not support: they get a queue per day instead
        arguments.put("x-expires", delay + DELAY_QUEUE_LEASE + (options.delay().dailyQueues() ? ONE_DAY : 0));
        arguments.put("x-dead-letter-exchange", message.isRetry() ? "" : options.exchange().name());
        arguments.put("x-dead-letter-routing-key", getRoutingKey(message));
        arguments.putAll(options.delay().arguments());

        return arguments;
    }

    private void setUpOnce(Channel channel) throws IOException {
        if (!isSetUp) {
            synchronized (setupLock) {
                if (!isSetUp) {
                    declareExchangeAndQueues(channel);
                }
            }
        }
    }

    private void declareExchangeAndQueues(Channel channel) throws IOException {
        AmqpOptions.Exchange exchange = options.exchange();
        if (!exchange.name().isEmpty()) {
            channel.exchangeDeclare(exchange.name(), exchange.type(), exchange.durable(), exchange.autoDelete(), exchange.arguments());
        }
        for (Map.Entry<String, AmqpOptions.Binding> binding : exchange.bindings().entrySet()) {
            for (String key : binding.getValue().keys()) {
                channel.exchangeBind(exchange.name(), binding.getKey(), key, binding.getValue().arguments());
            }
        }
        for (Map.Entry<String, AmqpOptions.Queue> entry : options.queues().entrySet()) {
            declareQueue(channel, entry.getKey(), entry.getValue());
            if (!exchange.name().isEmpty()) {
                bindQueue(channel, entry.getKey(), exchange.name(), entry.getValue().binding());
            }
            for (Map.Entry<String, AmqpOptions.Binding> binding : entry.getValue().bindings().entrySet()) {
                bindQueue(channel, entry.getKey(), binding.getKey(), binding.getValue());
            }
        }
        isSetUp = true;
    }

    private void declareDelayExchange(Channel channel) throws IOException {
        channel.exchangeDeclare(options.delay().exchangeName(), "direct", true);
        isDelaySetUp = true;
    }

    private static int declareQueue(Channel channel, String name, AmqpOptions.Queue queue) throws IOException {
        return channel.queueDeclare(name, queue.durable(), queue.exclusive(), queue.autoDelete(), queue.arguments()).getMessageCount();
    }

    private static void bindQueue(Channel channel, String name, String exchangeName, AmqpOptions.Binding binding) throws IOException {
        for (String key : binding.keys()) {
            channel.queueBind(name, exchangeName, key, binding.arguments());
        }
    }

    private void subscribe(Channel channel, List<String> queueNames, int fetchSize) throws IOException {
        int prefetchCount = Math.max(options.prefetchCount(), fetchSize);
        if (prefetchCount != appliedPrefetchCount) {
            channel.basicQos(prefetchCount);
            appliedPrefetchCount = prefetchCount;
        }
        BlockingQueue<Received> target = pushed;
        Set<String> consumed = consumedQueues;
        for (String queueName : queueNames) {
            if (consumed.add(queueName)) {
                channel.basicConsume(queueName, false,
                    (tag, delivery) -> target.add(new Received(new AmqpReceivedStamp(queueName, delivery.getEnvelope(), delivery.getProperties(), channel), delivery.getBody())),
                    // the broker cancels the consumer when its queue is deleted: subscribing again tells it
                    tag -> consumed.remove(queueName));
            }
        }
    }

    /** Runs the action on the channel that receives, a second time when the connection was lost. */
    private <T> T receive(Action<T> action) {
        try {
            try {
                return action.run(getReceivingChannel());
            } catch (IOException | ShutdownSignalException e) {
                if (!isConnectionLost(e)) {
                    throw e;
                }

                return action.run(getReceivingChannel());
            }
        } catch (IOException | ShutdownSignalException e) {
            throw toTransportException(e);
        }
    }

    private Channel getReceivingChannel() throws IOException {
        if (receiving == null || !receiving.isOpen()) {
            receiving = openChannel();
            consumedQueues = ConcurrentHashMap.newKeySet();
            pushed = new LinkedBlockingQueue<>();
            appliedPrefetchCount = 0;
            setUpOnce(receiving);
        }

        return receiving;
    }

    private void settle(AmqpReceivedStamp stamp, String outcome, Action<Void> action) {
        try {
            action.run(stamp.getChannel());
        } catch (IOException | ShutdownSignalException e) {
            throw new TransportException("The message could not be %s, so the AMQP broker will deliver it again: %s".formatted(outcome, describe(e)), e);
        }
    }

    private <T> T withNewChannel(Action<T> action) {
        Channel channel = null;
        try {
            channel = openChannel();

            return action.run(channel);
        } catch (IOException | ShutdownSignalException e) {
            throw toTransportException(e);
        } finally {
            closeQuietly(channel);
        }
    }

    private static void closeQuietly(Channel channel) {
        if (channel != null && channel.isOpen()) {
            try {
                channel.abort();
            } catch (IOException e) {
                LOGGER.debug("An AMQP channel could not be closed.", e);
            }
        }
    }

    /** Tells a lost connection from an error of the operation, for which the broker closes the channel only. */
    private static boolean isConnectionLost(Exception e) {
        ShutdownSignalException signal = findSignal(e);

        return signal == null || signal.isHardError();
    }

    private static TransportException toTransportException(Exception e) {
        return new TransportException("The AMQP operation failed: " + describe(e), e);
    }

    /** Returns the reason that the broker gives, if any. */
    private static String describe(Exception e) {
        ShutdownSignalException signal = findSignal(e);
        if (signal != null && signal.getReason() instanceof AMQP.Channel.Close close) {
            return close.getReplyText();
        }
        if (signal != null && signal.getReason() instanceof AMQP.Connection.Close close) {
            return close.getReplyText();
        }

        return Throwables.describe(e);
    }

    private static ShutdownSignalException findSignal(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof ShutdownSignalException signal) {
                return signal;
            }
        }

        return null;
    }
}
