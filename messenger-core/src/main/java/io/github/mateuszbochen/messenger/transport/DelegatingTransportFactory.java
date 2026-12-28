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

import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import io.github.mateuszbochen.messenger.transport.serialization.MessageSerializer;

import java.util.List;
import java.util.Map;

/** Creates a transport with the first factory that supports its DSN. */
public class DelegatingTransportFactory implements TransportFactory {

    private final List<TransportFactory> factories;

    public DelegatingTransportFactory(List<? extends TransportFactory> factories) {
        this.factories = List.copyOf(factories);
    }

    @Override
    public Transport createTransport(String dsn, Map<String, Object> options, MessageSerializer serializer) {
        for (TransportFactory factory : factories) {
            if (factory.supports(dsn, options)) {
                return factory.createTransport(dsn, options, serializer);
            }
        }
        // the rest of a DSN can hold credentials
        int schemeEnd = dsn.indexOf("://");
        throw new InvalidArgumentException("No transport supports the given Messenger DSN%s. Register a TransportFactory for it.".formatted(schemeEnd < 0 ? "" : " with the scheme \"" + dsn.substring(0, schemeEnd) + '"'));
    }

    @Override
    public boolean supports(String dsn, Map<String, Object> options) {
        return factories.stream().anyMatch(factory -> factory.supports(dsn, options));
    }
}
