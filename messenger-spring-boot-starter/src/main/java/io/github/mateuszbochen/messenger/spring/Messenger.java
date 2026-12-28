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
import io.github.mateuszbochen.messenger.command.CommandIo;
import io.github.mateuszbochen.messenger.command.MessengerConsole;
import io.github.mateuszbochen.messenger.event.EventDispatcher;
import io.github.mateuszbochen.messenger.failure.FailedMessageRepository;
import io.github.mateuszbochen.messenger.transport.Sender;
import io.github.mateuszbochen.messenger.transport.Transport;
import io.github.mateuszbochen.messenger.util.ServiceLocator;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.ApplicationEventPublisher;

/**
 * Gives access to the buses, the transports and the commands made from the configuration.
 *
 * <p>They are created once all the beans exist, or on the first dispatch when a bean dispatches a message while the application starts.
 */
public class Messenger implements SmartInitializingSingleton, DisposableBean {

    private final MessengerProperties properties;
    private final ConfigurableListableBeanFactory beanFactory;
    private final ApplicationEventPublisher eventPublisher;
    private volatile MessengerRuntime runtime;

    public Messenger(MessengerProperties properties, ConfigurableListableBeanFactory beanFactory, ApplicationEventPublisher eventPublisher) {
        this.properties = properties;
        this.beanFactory = beanFactory;
        this.eventPublisher = eventPublisher;
    }

    @Override
    public void afterSingletonsInstantiated() {
        runtime();
    }

    public MessageBus getBus(String name) {
        return runtime().buses().get(name);
    }

    /** Returns the bus that finds the bus of a message with its {@code BusNameStamp}, as workers do. */
    public RoutableMessageBus getRoutableBus() {
        return runtime().routableBus();
    }

    /** Returns the transports to receive messages from, by name. */
    public ServiceLocator<Transport> getTransports() {
        return ServiceLocator.of(runtime().transports());
    }

    /** Returns the senders of the transports, by name: the ones that have an outbox store messages in it. */
    public ServiceLocator<Sender> getSenders() {
        return ServiceLocator.of(runtime().senders());
    }

    /** Returns the dispatcher of the events of workers, to pass to a {@code Worker}. */
    public EventDispatcher getEventDispatcher() {
        return runtime().eventDispatcher();
    }

    public FailedMessageRepository getFailedMessages() {
        return runtime().failedMessages();
    }

    /** Creates a console with the {@code messenger:*} commands. */
    public MessengerConsole createConsole(CommandIo io) {
        return new MessengerConsole(runtime().commands().get(), io);
    }

    @Override
    public void destroy() {
        MessengerRuntime created = runtime;
        if (created != null) {
            created.close();
        }
    }

    private MessengerRuntime runtime() {
        MessengerRuntime created = runtime;
        if (created == null) {
            synchronized (this) {
                created = runtime;
                if (created == null) {
                    runtime = created = new MessengerRuntimeFactory(properties, beanFactory, eventPublisher).create();
                }
            }
        }

        return created;
    }
}
