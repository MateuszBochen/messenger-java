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

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.annotation.AsMessage;
import io.github.mateuszbochen.messenger.exception.MessengerException;
import io.github.mateuszbochen.messenger.stamp.TransportNamesStamp;
import io.github.mateuszbochen.messenger.util.ClassHierarchy;
import io.github.mateuszbochen.messenger.util.ServiceLocator;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Finds the senders of a message from its {@link TransportNamesStamp}, else from the routing configuration, else from {@link AsMessage}.
 *
 * <p>The routing is looked up by the class of the message, its parents and its interfaces. Wildcards ({@code com.acme.order.*}, then "*") are
 * fallbacks: they are ignored once a sender matched.
 */
public class DefaultSendersLocator implements SendersLocator {

    private final Map<String, List<String>> routing;
    private final ServiceLocator<? extends Sender> senders;
    private final Map<Class<?>, List<String>> aliasesByClass = new ConcurrentHashMap<>();

    /**
     * @param routing the names of the senders by type, given as a class name, a package wildcard or "*"
     * @param senders the senders by name
     */
    public DefaultSendersLocator(Map<String, List<String>> routing, ServiceLocator<? extends Sender> senders) {
        this.routing = Map.copyOf(routing);
        this.senders = senders;
    }

    @Override
    public Map<String, Sender> getSenders(Envelope envelope) {
        TransportNamesStamp stamp = envelope.last(TransportNamesStamp.class);
        List<String> aliases = stamp != null ? stamp.transportNames()
            : aliasesByClass.computeIfAbsent(envelope.getMessage().getClass(), type -> getSenderAliases(type, routing));

        Map<String, Sender> found = new LinkedHashMap<>();
        for (String alias : aliases) {
            if (!senders.has(alias)) {
                throw new MessengerException("Invalid senders configuration: sender \"%s\" is not in the senders locator.".formatted(alias));
            }
            found.put(alias, senders.get(alias));
        }

        return found;
    }

    /** Returns the names of the senders of a message class. */
    public static List<String> getSenderAliases(Class<?> messageClass, Map<String, List<String>> routing) {
        Set<String> aliases = new LinkedHashSet<>();
        for (String type : ClassHierarchy.typeNames(messageClass)) {
            if (!type.endsWith("*") || aliases.isEmpty()) {
                aliases.addAll(routing.getOrDefault(type, List.of()));
            }
        }
        // the configuration overrides the annotations, which allows environment-specific transports
        if (aliases.isEmpty()) {
            for (Class<?> type : ClassHierarchy.of(messageClass)) {
                AsMessage annotation = type.getDeclaredAnnotation(AsMessage.class);
                if (annotation != null) {
                    aliases.addAll(List.of(annotation.transport()));
                }
            }
        }

        return List.copyOf(aliases);
    }
}
