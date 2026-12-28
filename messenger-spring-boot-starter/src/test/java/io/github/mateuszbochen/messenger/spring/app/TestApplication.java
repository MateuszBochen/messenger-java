/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.spring.app;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.annotation.AsMessageHandler;
import io.github.mateuszbochen.messenger.transport.Transport;
import io.github.mateuszbochen.messenger.transport.TransportFactory;
import io.github.mateuszbochen.messenger.transport.memory.InMemoryTransport;
import io.github.mateuszbochen.messenger.transport.serialization.MessageSerializer;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

import java.util.Map;

/** A small application, run in this JVM by tests or in another one by {@code MessengerCommandLineTest}. */
@SpringBootApplication
public class TestApplication {

    public static void main(String[] args) {
        SpringApplication.run(TestApplication.class, args);
    }

    @Bean
    TransportFactory slowTransportFactory() {
        return new TransportFactory() {
            @Override
            public Transport createTransport(String dsn, Map<String, Object> options, MessageSerializer serializer) {
                InMemoryTransport transport = new InMemoryTransport(serializer);
                transport.send(new Envelope(new OrderPlaced("preloaded")));

                return transport;
            }

            @Override
            public boolean supports(String dsn, Map<String, Object> options) {
                return dsn.startsWith("preloaded://");
            }
        };
    }

    @Component
    static class Orders implements DisposableBean {
        @AsMessageHandler
        void on(OrderPlaced order) throws InterruptedException {
            System.out.println("HANDLING " + order.id());
            Thread.sleep(1500);
            System.out.println("HANDLED " + order.id());
        }

        @Override
        public void destroy() {
            System.out.println("DESTROYED");
        }
    }
}
