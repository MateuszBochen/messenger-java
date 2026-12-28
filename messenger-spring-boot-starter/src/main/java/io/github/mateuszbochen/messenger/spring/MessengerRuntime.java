/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.spring;

import io.github.mateuszbochen.messenger.MessageBus;
import io.github.mateuszbochen.messenger.RoutableMessageBus;
import io.github.mateuszbochen.messenger.command.Command;
import io.github.mateuszbochen.messenger.event.SimpleEventDispatcher;
import io.github.mateuszbochen.messenger.failure.FailedMessageRepository;
import io.github.mateuszbochen.messenger.transport.CloseableTransport;
import io.github.mateuszbochen.messenger.transport.Sender;
import io.github.mateuszbochen.messenger.transport.Transport;
import io.github.mateuszbochen.messenger.util.ServiceLocator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** What the configuration describes, once created. */
record MessengerRuntime(ServiceLocator<MessageBus> buses, RoutableMessageBus routableBus, Map<String, Transport> transports, Map<String, Sender> senders,
    SimpleEventDispatcher eventDispatcher, FailedMessageRepository failedMessages, Supplier<List<Command>> commands) {

    private static final Logger LOGGER = LoggerFactory.getLogger(MessengerRuntime.class);

    void close() {
        transports.forEach((name, transport) -> {
            if (transport instanceof CloseableTransport closeable) {
                try {
                    closeable.close();
                } catch (RuntimeException e) {
                    LOGGER.warn("Could not close the \"{}\" transport", name, e);
                }
            }
        });
    }
}
