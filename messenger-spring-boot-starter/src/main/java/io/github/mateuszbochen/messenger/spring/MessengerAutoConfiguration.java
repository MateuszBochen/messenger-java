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

import io.github.mateuszbochen.messenger.WorkerRestarter;
import io.github.mateuszbochen.messenger.transport.memory.InMemoryTransportFactory;
import io.github.mateuszbochen.messenger.util.FileKeyValueStore;
import io.github.mateuszbochen.messenger.util.KeyValueStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

import java.nio.file.Path;

/** Configures the message buses from the {@code messenger.*} properties and from the beans of the application. */
@AutoConfiguration
@EnableConfigurationProperties(MessengerProperties.class)
public class MessengerAutoConfiguration {

    /** Name of the bean that stores the signal of {@code messenger:stop-workers}. Define a shared one when workers run on several machines. */
    public static final String SIGNAL_STORE_BEAN_NAME = "messengerSignalStore";

    @Bean
    static MessageBusRegistrar messengerBusRegistrar(Environment environment) {
        return new MessageBusRegistrar(environment);
    }

    @Bean
    @ConditionalOnMissingBean
    Messenger messenger(MessengerProperties properties, ConfigurableListableBeanFactory beanFactory, ApplicationEventPublisher eventPublisher) {
        return new Messenger(properties, beanFactory, eventPublisher);
    }

    @Bean
    @ConditionalOnMissingBean
    InMemoryTransportFactory messengerInMemoryTransportFactory() {
        return new InMemoryTransportFactory();
    }

    @Bean(SIGNAL_STORE_BEAN_NAME)
    @ConditionalOnMissingBean(name = SIGNAL_STORE_BEAN_NAME)
    KeyValueStore messengerSignalStore(MessengerProperties properties, Environment environment) {
        Path directory = properties.signalDirectory();
        if (directory == null) {
            String application = environment.getProperty("spring.application.name", "application").replaceAll("[^\\w.-]", "_");
            directory = Path.of(System.getProperty("java.io.tmpdir"), "messenger-" + System.getProperty("user.name").replaceAll("[^\\w.-]", "_") + "-" + application);
        }

        return new FileKeyValueStore(directory);
    }

    @Bean
    @ConditionalOnMissingBean
    WorkerRestarter messengerWorkerRestarter(@Qualifier(SIGNAL_STORE_BEAN_NAME) KeyValueStore store) {
        return new WorkerRestarter(store);
    }

    @Bean
    @ConditionalOnMissingBean
    MessengerCommandRunner messengerCommandRunner(Messenger messenger, ConfigurableApplicationContext context) {
        return new MessengerCommandRunner(messenger, context);
    }
}
