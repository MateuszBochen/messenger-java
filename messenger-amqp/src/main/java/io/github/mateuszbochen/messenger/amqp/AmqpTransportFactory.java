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

import io.github.mateuszbochen.messenger.transport.TransportFactory;
import io.github.mateuszbochen.messenger.transport.serialization.MessageSerializer;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Creates AMQP transports: {@code amqp://user:password@host:5672/vhost/exchange}, or {@code amqps://} to use TLS.
 *
 * <p>The options can be given in the query of the DSN, which wins, or as a map. Their names can be written with dashes or underscores.
 *
 * <ul>
 *   <li>{@code host}, {@code port}, {@code vhost}, {@code user}, {@code password}: used when the DSN does not tell them
 *   <li>{@code exchange}: {@code name} ("messages" by default, empty for the default exchange), {@code type} ("fanout" by default),
 *       {@code default_publish_routing_key}, {@code durable} (true by default), {@code auto_delete}, {@code arguments}, and {@code bindings}:
 *       the source exchanges to bind this exchange to, by name, with their {@code binding_keys} and {@code binding_arguments}
 *   <li>{@code queues}: the queues to consume, by name, with their {@code binding_keys}, {@code binding_arguments}, {@code durable} (true by
 *       default), {@code exclusive}, {@code auto_delete}, {@code arguments}, and {@code bindings} to additional exchanges. One queue named
 *       after the exchange by default, or none when set to false
 *   <li>{@code delay}: how delayed messages and retries wait in queues of their own. {@code exchange_name} ("delays" by default),
 *       {@code queue_name_pattern} ("delay_%exchange_name%_%routing_key%_%delay%" by default), {@code arguments} of these queues,
 *       {@code granularity} (delays are rounded up to a multiple of this number of milliseconds, to two significant digits by default) and
 *       {@code daily_delay_queues} (needed by quorum queues, whose lease cannot be renewed)
 *   <li>{@code auto_setup}: whether to create the exchanges and the queues on first use, true by default
 *   <li>{@code confirm_timeout}: how many seconds to wait for the broker to confirm the messages it receives, 10 by default. With 0, messages
 *       are sent without waiting, and can be lost without any error
 *   <li>{@code prefetch_count}: when positive, the broker pushes up to this number of messages per queue instead of being asked for each of
 *       them. It is faster, but the broker decides in which order the queues are served, and a worker that stops leaves these messages to be
 *       redelivered
 *   <li>{@code read_timeout}: how many seconds to wait for a message when {@code prefetch_count} is set, 1 by default
 *   <li>{@code connect_timeout}, {@code rpc_timeout}, {@code heartbeat}, in seconds, {@code frame_max}, {@code channel_max},
 *       {@code connection_name}: tune the connection
 *   <li>{@code cacert}, {@code cert}, {@code key}: paths of PEM files for {@code amqps://}. The certificates that the JVM trusts are used
 *       without {@code cacert}
 *   <li>{@code verify}: whether to verify the certificate and the name of the server, true by default
 * </ul>
 */
public class AmqpTransportFactory implements TransportFactory {

    @Override
    public AmqpTransport createTransport(String dsn, Map<String, Object> options, MessageSerializer serializer) {
        Map<String, Object> transportOptions = new LinkedHashMap<>(options);
        transportOptions.remove("transport_name");

        return new AmqpTransport(new AmqpConnection(AmqpOptions.parse(dsn, transportOptions)), serializer);
    }

    @Override
    public boolean supports(String dsn, Map<String, Object> options) {
        return dsn.startsWith("amqp://") || dsn.startsWith("amqps://");
    }
}
