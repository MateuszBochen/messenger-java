/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.transport.sync;

import io.github.mateuszbochen.messenger.MessageBus;
import io.github.mateuszbochen.messenger.event.EventDispatcher;
import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import io.github.mateuszbochen.messenger.retry.RetryStrategy;
import io.github.mateuszbochen.messenger.transport.DsnOptions;
import io.github.mateuszbochen.messenger.transport.Sender;
import io.github.mateuszbochen.messenger.transport.TransportFactory;
import io.github.mateuszbochen.messenger.transport.serialization.MessageSerializer;
import io.github.mateuszbochen.messenger.util.ServiceLocator;

import java.util.Map;

/**
 * Creates sync transports.
 *
 * <p>The {@code retry} and {@code failure_transport} boolean options, given in the DSN query or in the transport options, enable the retry
 * strategy and the failure transport that are configured for the transport. Both locators are keyed by transport name.
 */
public class SyncTransportFactory implements TransportFactory {

    private final MessageBus messageBus;
    private final ServiceLocator<? extends RetryStrategy> retryStrategies;
    private final ServiceLocator<? extends Sender> failureSenders;
    private final EventDispatcher eventDispatcher;

    public SyncTransportFactory(MessageBus messageBus) {
        this(messageBus, ServiceLocator.empty(), ServiceLocator.empty(), EventDispatcher.none());
    }

    public SyncTransportFactory(MessageBus messageBus, ServiceLocator<? extends RetryStrategy> retryStrategies, ServiceLocator<? extends Sender> failureSenders, EventDispatcher eventDispatcher) {
        this.messageBus = messageBus;
        this.retryStrategies = retryStrategies;
        this.failureSenders = failureSenders;
        this.eventDispatcher = eventDispatcher;
    }

    @Override
    public SyncTransport createTransport(String dsn, Map<String, Object> options, MessageSerializer serializer) {
        Map<String, Object> merged = DsnOptions.merge(dsn, options);
        String name = String.valueOf(merged.getOrDefault("transport_name", "sync"));

        return new SyncTransport(messageBus, find(retryStrategies, merged, "retry", "retry strategy", name), find(failureSenders, merged, "failure_transport", "failure transport", name), eventDispatcher);
    }

    @Override
    public boolean supports(String dsn, Map<String, Object> options) {
        return dsn.startsWith("sync://");
    }

    private static <T> T find(ServiceLocator<T> services, Map<String, Object> options, String option, String description, String name) {
        if (!DsnOptions.getBoolean(options, option, name)) {
            return null;
        }
        if (!services.has(name)) {
            throw new InvalidArgumentException("The \"%s\" option is enabled on the \"%s\" transport but no %s is configured for it.".formatted(option, name, description));
        }

        return services.get(name);
    }
}
