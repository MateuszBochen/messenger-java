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

import io.github.mateuszbochen.messenger.annotation.AsMessageHandler;
import io.github.mateuszbochen.messenger.exception.LogicException;
import io.github.mateuszbochen.messenger.util.ClassHierarchy;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/** A handler and the type of the messages it handles. */
public record HandlerRegistration(Class<?> messageType, HandlerDescriptor descriptor) {

    /** Finds the handlers of an object: itself when it is a {@link MessageHandler}, and its {@link AsMessageHandler} methods. */
    public static List<HandlerRegistration> discover(Object handler) {
        return discover(handler, handler.getClass());
    }

    /** @param handlerClass the class that declares the handlers, which differs from the class of the object when that one is a proxy */
    public static List<HandlerRegistration> discover(Object handler, Class<?> handlerClass) {
        List<HandlerRegistration> registrations = new ArrayList<>();
        AsMessageHandler[] annotations = handlerClass.getAnnotationsByType(AsMessageHandler.class);
        for (AsMessageHandler annotation : annotations) {
            registrations.add(handler instanceof MessageHandler<?, ?> messageHandler && annotation.method().isEmpty()
                ? ofMessageHandler(messageHandler, handlerClass, annotation.handles(), HandlerOptions.of(annotation))
                : ofMethod(handler, handlerClass, findMethod(handlerClass, annotation.method().isEmpty() ? "handle" : annotation.method()), annotation));
        }
        if (annotations.length == 0 && handler instanceof MessageHandler<?, ?> messageHandler) {
            registrations.add(ofMessageHandler(messageHandler, handlerClass, void.class, HandlerOptions.DEFAULTS));
        }

        Set<String> seen = new HashSet<>();
        for (Class<?> c = handlerClass; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Method method : c.getDeclaredMethods()) {
                // an overridden method is registered once, with the annotations of the overriding one
                if (method.isBridge() || method.isSynthetic() || !seen.add(method.getName() + Arrays.toString(method.getParameterTypes()))) {
                    continue;
                }
                for (AsMessageHandler annotation : method.getAnnotationsByType(AsMessageHandler.class)) {
                    if (!annotation.method().isEmpty()) {
                        throw new LogicException("The AsMessageHandler annotation cannot declare a method on \"%s::%s()\".".formatted(c.getName(), method.getName()));
                    }
                    registrations.add(ofMethod(handler, handlerClass, method, annotation));
                }
            }
        }

        return registrations;
    }

    private static HandlerRegistration ofMessageHandler(MessageHandler<?, ?> handler, Class<?> handlerClass, Class<?> handles, HandlerOptions options) {
        Class<?> type = handles == void.class ? ClassHierarchy.resolveTypeArgument(handlerClass, MessageHandler.class, 0) : handles;
        if (type == null) {
            throw new LogicException("The message type of the handler \"%s\" cannot be guessed, set it with @AsMessageHandler(handles = ...).".formatted(handlerClass.getName()));
        }

        return new HandlerRegistration(type, HandlerDescriptor.of(handlerClass.getName() + "::handle", handler, options));
    }

    private static HandlerRegistration ofMethod(Object handler, Class<?> handlerClass, Method method, AsMessageHandler annotation) {
        HandlerDescriptor descriptor = HandlerDescriptor.ofMethod(handler, handlerClass, method, HandlerOptions.of(annotation));

        return new HandlerRegistration(annotation.handles() == void.class ? method.getParameterTypes()[0] : annotation.handles(), descriptor);
    }

    private static Method findMethod(Class<?> type, String name) {
        List<Method> methods = Stream.concat(Arrays.stream(type.getMethods()), Arrays.stream(type.getDeclaredMethods())).distinct()
            .filter(method -> method.getName().equals(name) && !method.isBridge()).toList();
        if (methods.size() != 1) {
            throw new LogicException("The handler \"%s\" must have exactly one \"%s()\" method, %d found.".formatted(type.getName(), name, methods.size()));
        }

        return methods.get(0);
    }
}
