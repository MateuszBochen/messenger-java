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

import static org.junit.jupiter.api.Assertions.*;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.annotation.AsMessage;
import io.github.mateuszbochen.messenger.exception.MessengerException;
import io.github.mateuszbochen.messenger.fixtures.DummyMessage;
import io.github.mateuszbochen.messenger.stamp.TransportNamesStamp;
import io.github.mateuszbochen.messenger.transport.memory.InMemoryTransport;
import io.github.mateuszbochen.messenger.util.ServiceLocator;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

class SendersLocatorTest {

    @AsMessage(transport = "annotated")
    interface Annotated {
    }

    record AnnotatedMessage() implements Annotated {
    }

    private static List<String> aliases(Class<?> type, Map<String, List<String>> routing) {
        return DefaultSendersLocator.getSenderAliases(type, routing);
    }

    @Test
    void usesWildcardsAsFallbackOnly() {
        assertEquals(List.of("a"), aliases(DummyMessage.class, Map.of(DummyMessage.class.getName(), List.of("a"), "*", List.of("b"))));
        assertEquals(List.of("b"), aliases(DummyMessage.class, Map.of("*", List.of("b"))));
        assertEquals(List.of("c"), aliases(DummyMessage.class, Map.of("*", List.of("b"), DummyMessage.class.getPackageName() + ".*", List.of("c"))));
    }

    @Test
    void readsTheAnnotationUnlessTheConfigurationOverridesIt() {
        assertEquals(List.of("annotated"), aliases(AnnotatedMessage.class, Map.of()));
        assertEquals(List.of("b"), aliases(AnnotatedMessage.class, Map.of("*", List.of("b"))));
    }

    @Test
    void obeysTheTransportNamesStamp() {
        InMemoryTransport a = new InMemoryTransport();
        DefaultSendersLocator locator = new DefaultSendersLocator(Map.of(), ServiceLocator.of(Map.of("a", a)));

        assertEquals(Map.of("a", a), locator.getSenders(new Envelope(new DummyMessage("x"), TransportNamesStamp.of("a"))));
        assertThrows(MessengerException.class, () -> locator.getSenders(new Envelope(new DummyMessage("x"), TransportNamesStamp.of("unknown"))));
    }
}
