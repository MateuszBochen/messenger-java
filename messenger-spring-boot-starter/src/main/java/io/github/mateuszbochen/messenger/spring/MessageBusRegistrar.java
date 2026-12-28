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

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.MessageBus;
import io.github.mateuszbochen.messenger.exception.LogicException;
import io.github.mateuszbochen.messenger.stamp.Stamp;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.core.env.Environment;

import java.util.Collection;

/** Registers a bean for each configured bus, named after it. The default bus is the primary one. */
class MessageBusRegistrar implements BeanDefinitionRegistryPostProcessor {

    private final Environment environment;

    MessageBusRegistrar(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void postProcessBeanDefinitionRegistry(BeanDefinitionRegistry registry) {
        MessengerProperties properties = MessengerProperties.bind(environment);
        for (String name : properties.buses().keySet()) {
            if (registry.containsBeanDefinition(name)) {
                throw new LogicException("Invalid Messenger configuration: the bus \"%s\" cannot be registered, as a bean has the same name.".formatted(name));
            }
            // the bus is resolved on the first dispatch, so that a handler can have the bus injected
            RootBeanDefinition definition = new RootBeanDefinition(MessageBus.class,
                () -> new LazyMessageBus(name, ((BeanFactory) registry).getBeanProvider(Messenger.class)));
            definition.setPrimary(name.equals(properties.defaultBus()));
            registry.registerBeanDefinition(name, definition);
        }
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
    }

    private record LazyMessageBus(String name, ObjectProvider<Messenger> messenger) implements MessageBus {
        @Override
        public Envelope dispatch(Object message, Collection<? extends Stamp> stamps) {
            return messenger.getObject().getBus(name).dispatch(message, stamps);
        }

        @Override
        public String toString() {
            return "MessageBus[" + name + "]";
        }
    }
}
