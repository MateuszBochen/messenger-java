/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.handler;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.stamp.ReceivedStamp;
import io.github.mateuszbochen.messenger.util.ClassHierarchy;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Finds the handlers registered for the class of a message, its parents, its interfaces, the wildcards of its package
 * ({@code com.acme.order.*}, {@code com.acme.*}) and "*", in that order.
 */
public class DefaultHandlersLocator implements HandlersLocator {

    private final Map<String, List<HandlerDescriptor>> handlers;

    /** @param handlers the handlers by type, given as a class name, a package wildcard or "*" */
    public DefaultHandlersLocator(Map<String, List<HandlerDescriptor>> handlers) {
        Map<String, List<HandlerDescriptor>> copy = new HashMap<>();
        handlers.forEach((type, descriptors) -> copy.put(type, List.copyOf(descriptors)));
        this.handlers = copy;
    }

    /** Locates handlers for a single message type. */
    public static DefaultHandlersLocator of(Class<?> type, HandlerDescriptor... descriptors) {
        return new DefaultHandlersLocator(Map.of(type.getName(), List.of(descriptors)));
    }

    @Override
    public List<HandlerDescriptor> getHandlers(Envelope envelope) {
        Map<String, HandlerDescriptor> found = new LinkedHashMap<>();
        for (String type : ClassHierarchy.typeNames(envelope.getMessage().getClass())) {
            for (HandlerDescriptor descriptor : handlers.getOrDefault(type, List.of())) {
                if (shouldHandle(envelope, descriptor)) {
                    found.putIfAbsent(descriptor.getName(), descriptor);
                }
            }
        }

        return List.copyOf(found.values());
    }

    private static boolean shouldHandle(Envelope envelope, HandlerDescriptor descriptor) {
        ReceivedStamp received = envelope.last(ReceivedStamp.class);
        String expectedTransport = descriptor.getOptions().fromTransport();

        return received == null || expectedTransport == null || expectedTransport.equals(received.transportName());
    }
}
