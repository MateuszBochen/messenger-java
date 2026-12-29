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

import static org.junit.jupiter.api.Assertions.*;

import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import io.github.mateuszbochen.messenger.MessageBus;
import io.github.mateuszbochen.messenger.annotation.AsMessage;
import io.github.mateuszbochen.messenger.annotation.AsMessageHandler;
import io.github.mateuszbochen.messenger.command.CommandIo;
import io.github.mateuszbochen.messenger.spring.Messenger;
import io.github.mateuszbochen.messenger.spring.MessengerAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/** Uses the transport as an application does: with the starter, a YAML file and the console commands. */
@EnabledIfEnvironmentVariable(named = "MESSENGER_TEST_AMQP_DSN", matches = ".+")
@Timeout(60)
class AmqpSpringTest {

    @AsMessage
    public record Invoice(String id) {
    }

    @Configuration
    static class App {
        static final List<String> CALLS = new CopyOnWriteArrayList<>();

        @AsMessageHandler
        void on(Invoice invoice) {
            CALLS.add(invoice.id());
            if (invoice.id().equals("bad")) {
                throw new IllegalStateException("failure");
            }
        }
    }

    @Test
    void isFoundByTheStarter() throws Exception {
        String name = "test_" + UUID.randomUUID().toString().substring(0, 8);
        String yaml = """
            messenger:
              failure-transport: failed
              routing:
                "[%1$s]": async
              transports:
                async:
                  dsn: "%2$s"
                  retry-strategy: { max-retries: 2, delay: 20ms, jitter: 0 }
                  options:
                    exchange:
                      name: %3$s
                      type: direct
                      default_publish_routing_key: normal
                    queues:
                      %3$s:
                        binding_keys: [normal, other]
                        arguments:
                          x-max-priority: 5
                failed: "%2$s/%%2f/%3$s_failed"
            """.formatted(Invoice.class.getName(), System.getenv("MESSENGER_TEST_AMQP_DSN"), name);

        new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(MessengerAutoConfiguration.class))
            .withUserConfiguration(App.class)
            .withInitializer(context -> {
                try {
                    new org.springframework.boot.env.YamlPropertySourceLoader().load("test", new org.springframework.core.io.ByteArrayResource(yaml.getBytes(StandardCharsets.UTF_8)))
                        .forEach(context.getEnvironment().getPropertySources()::addLast);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            })
            .run(context -> {
                Messenger messenger = context.getBean(Messenger.class);
                AmqpTransport async = (AmqpTransport) messenger.getTransports().get("async");
                try {
                    assertEquals(0, run(messenger, "messenger:setup-transports"));
                    MessageBus bus = context.getBean(MessageBus.class);
                    bus.dispatch(new Invoice("good"));
                    bus.dispatch(new Invoice("bad"));
                    assertEquals(2, async.getMessageCount());

                    assertEquals(0, run(messenger, "messenger:consume", "async", "--limit=4", "--time-limit=20", "--sleep=0.05"));
                    assertEquals(List.of("good", "bad", "bad", "bad"), App.CALLS);
                    assertEquals(0, async.getMessageCount());
                    assertEquals(1, ((AmqpTransport) messenger.getTransports().get("failed")).getMessageCount());

                    App.CALLS.clear();
                    assertEquals(1, run(messenger, "messenger:failed:retry", "--force"), "the message fails again");
                    assertEquals("bad", App.CALLS.get(0));
                } finally {
                    ConnectionFactory factory = new ConnectionFactory();
                    factory.setUri(System.getenv("MESSENGER_TEST_AMQP_DSN"));
                    try (Connection connection = factory.newConnection(); Channel channel = connection.createChannel()) {
                        for (String queue : List.of(name, name + "_failed")) {
                            channel.queueDelete(queue);
                            channel.exchangeDelete(queue);
                        }
                    }
                }
            });
    }

    private static int run(Messenger messenger, String... args) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        PrintStream stream = new PrintStream(output, true, StandardCharsets.UTF_8);
        int code = messenger.createConsole(new CommandIo(new BufferedReader(new StringReader("")), stream, stream)).run(args);
        System.out.println(output.toString(StandardCharsets.UTF_8));

        return code;
    }
}
