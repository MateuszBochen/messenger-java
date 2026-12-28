/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.transport.memory;

import io.github.mateuszbochen.messenger.transport.DsnOptions;
import io.github.mateuszbochen.messenger.transport.TransportFactory;
import io.github.mateuszbochen.messenger.transport.serialization.MessageSerializer;

import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/** Creates in-memory transports: {@code in-memory://}, or {@code in-memory://?serialize=true} to encode the messages as other transports do. */
public class InMemoryTransportFactory implements TransportFactory {

    private final InstantSource clock;
    private final List<InMemoryTransport> createdTransports = new CopyOnWriteArrayList<>();

    public InMemoryTransportFactory() {
        this(InstantSource.system());
    }

    public InMemoryTransportFactory(InstantSource clock) {
        this.clock = clock;
    }

    @Override
    public InMemoryTransport createTransport(String dsn, Map<String, Object> options, MessageSerializer serializer) {
        Map<String, Object> merged = DsnOptions.merge(dsn, options);
        boolean serialize = DsnOptions.getBoolean(merged, "serialize", String.valueOf(merged.getOrDefault("transport_name", "in-memory")));
        InMemoryTransport transport = new InMemoryTransport(serialize ? serializer : null, clock);
        createdTransports.add(transport);

        return transport;
    }

    @Override
    public boolean supports(String dsn, Map<String, Object> options) {
        return dsn.startsWith("in-memory://");
    }

    /** Empties the created transports, for example between two tests. */
    public void reset() {
        createdTransports.forEach(InMemoryTransport::reset);
    }
}
