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
import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import io.github.mateuszbochen.messenger.exception.LogicException;
import io.github.mateuszbochen.messenger.stamp.Stamp;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

/** Describes a handler and its options. */
public final class HandlerDescriptor {

    /** Calls a handler. */
    @FunctionalInterface
    private interface Invoker {

        /** @param acknowledger the acknowledger for a batch handler, or null to handle the message synchronously */
        Object invoke(Envelope envelope, Acknowledger<Object> acknowledger, List<Object> additionalArguments) throws Throwable;
    }

    private final Invoker invoker;
    private final String name;
    private final BatchHandler<?, ?> batchHandler;
    private final HandlerOptions options;

    private HandlerDescriptor(Invoker invoker, String name, BatchHandler<?, ?> batchHandler, HandlerOptions options) {
        this.invoker = invoker;
        this.name = name;
        this.batchHandler = batchHandler;
        this.options = options;
    }

    /** Describes a handler named after its class. */
    public static HandlerDescriptor of(MessageHandler<?, ?> handler) {
        return of(handler, HandlerOptions.DEFAULTS);
    }

    /** Describes a handler named after its class. */
    public static HandlerDescriptor of(MessageHandler<?, ?> handler, HandlerOptions options) {
        Class<?> type = handler.getClass();
        if (type.isSynthetic() || type.isHidden()) {
            throw new InvalidArgumentException("A lambda has no stable name, which a retry needs to skip the handlers that succeeded: use HandlerDescriptor.of(name, handler, options) instead.");
        }

        return of(nameOf(type, "handle"), handler, options);
    }

    /**
     * Describes a handler with an explicit name.
     *
     * @param name must stay the same across processes and releases: it identifies the handlers that already succeeded when a message is retried
     */
    @SuppressWarnings("unchecked")
    public static HandlerDescriptor of(String name, MessageHandler<?, ?> handler, HandlerOptions options) {
        MessageHandler<Object, Object> simple = (MessageHandler<Object, Object>) handler;
        BatchHandler<Object, Object> batch = handler instanceof BatchHandler<?, ?> ? (BatchHandler<Object, Object>) handler : null;

        return new HandlerDescriptor((envelope, acknowledger, arguments) -> acknowledger != null && batch != null
            ? (Object) batch.handle(envelope.getMessage(), acknowledger)
            : simple.handle(envelope.getMessage()), name, batch, options);
    }

    /**
     * Describes a method of an object.
     *
     * <p>The first parameter gets the message. The next ones get the {@code HandlerArgumentsStamp} arguments, then by type the
     * {@link Envelope} or the last stamp of a class. A missing stamp is an error unless the parameter has an annotation named {@code Nullable}.
     *
     * @param targetClass the class to name the handler after, which differs from the class of the target when that one is a proxy
     */
    public static HandlerDescriptor ofMethod(Object target, Class<?> targetClass, Method method, HandlerOptions options) {
        if (method.getParameterCount() == 0) {
            throw new InvalidArgumentException("Handler \"%s\" must have a parameter for the message.".formatted(nameOf(targetClass, method.getName())));
        }
        if (!method.canAccess(Modifier.isStatic(method.getModifiers()) ? null : target)) {
            method.setAccessible(true);
        }
        String name = nameOf(targetClass, method.getName());

        return new HandlerDescriptor((envelope, acknowledger, arguments) -> {
            try {
                return method.invoke(target, resolveArguments(name, method, envelope, arguments));
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }, name, null, options);
    }

    /**
     * Calls the handler.
     *
     * @param acknowledger the acknowledger for a batch handler, or null to handle the message synchronously
     */
    public Object invoke(Envelope envelope, Acknowledger<Object> acknowledger, List<Object> additionalArguments) throws Throwable {
        return invoker.invoke(envelope, acknowledger, additionalArguments);
    }

    /** Describes the same handler with other options. */
    public HandlerDescriptor withOptions(HandlerOptions options) {
        return new HandlerDescriptor(invoker, name, batchHandler, options);
    }

    /** Returns the name that identifies the handler, with its alias. */
    public String getName() {
        return options.alias() == null ? name : name + "@" + options.alias();
    }

    /** Returns the batch handler, or null when the handler handles messages one by one. */
    public BatchHandler<?, ?> getBatchHandler() {
        return batchHandler;
    }

    public HandlerOptions getOptions() {
        return options;
    }

    @Override
    public String toString() {
        return getName();
    }

    private static String nameOf(Class<?> type, String method) {
        return type.getName() + "::" + method;
    }

    private static Object[] resolveArguments(String name, Method method, Envelope envelope, List<Object> additionalArguments) {
        Parameter[] parameters = method.getParameters();
        Object[] arguments = new Object[parameters.length];
        arguments[0] = envelope.getMessage();
        for (int i = 1; i < parameters.length; i++) {
            Class<?> type = parameters[i].getType();
            if (i <= additionalArguments.size()) {
                arguments[i] = additionalArguments.get(i - 1);
            } else if (type == Envelope.class) {
                arguments[i] = envelope;
            } else if (Stamp.class.isAssignableFrom(type)) {
                arguments[i] = envelope.last(type.asSubclass(Stamp.class));
                if (arguments[i] == null && !isNullable(parameters[i])) {
                    throw new LogicException("Handler \"%s\" requires a \"%s\" stamp for argument \"%s\", but the envelope carries none.".formatted(name, type.getName(), parameters[i].getName()));
                }
            } else {
                throw new LogicException("Handler \"%s\" has no value for argument \"%s\": only the message, the envelope, stamps and the arguments of a HandlerArgumentsStamp are supported.".formatted(name, parameters[i].getName()));
            }
        }

        return arguments;
    }

    private static boolean isNullable(Parameter parameter) {
        return Stream.concat(Arrays.stream(parameter.getAnnotations()), Arrays.stream(parameter.getAnnotatedType().getAnnotations()))
            .anyMatch(annotation -> annotation.annotationType().getSimpleName().equals("Nullable"));
    }
}
