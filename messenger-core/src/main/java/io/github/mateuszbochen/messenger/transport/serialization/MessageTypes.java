/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.transport.serialization;

import io.github.mateuszbochen.messenger.annotation.AsMessage;
import io.github.mateuszbochen.messenger.exception.LogicException;
import io.github.mateuszbochen.messenger.exception.MessageDecodingFailedException;
import io.github.mateuszbochen.messenger.util.ClassHierarchy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Maps the message classes to the type names sent to transports, and back.
 *
 * <p>Only the classes that were allowed can be decoded. The type name comes from the transport, and creating an instance of any class it names
 * would let whoever writes to the queue run code of the libraries of the application. These classes are allowed:
 * <ul>
 * <li>the ones given to {@link Builder#register} and {@link Builder#map};
 * <li>the ones annotated with {@link AsMessage}, directly or on a parent;
 * <li>the ones of the packages given to {@link Builder#allowPackage}, and the ones accepted by {@link Builder#allowIf}.
 * </ul>
 */
public final class MessageTypes {

    private final Map<String, Class<?>> classesByName;
    private final Map<Class<?>, String> namesByClass;
    private final List<Predicate<Class<?>>> allowed;
    private final ClassLoader classLoader;

    private MessageTypes(Builder builder) {
        this.classesByName = Map.copyOf(builder.classesByName);
        this.namesByClass = Map.copyOf(builder.namesByClass);
        this.allowed = List.copyOf(builder.allowed);
        this.classLoader = builder.classLoader;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Returns the type name to send for a message class. */
    public String nameOf(Class<?> messageClass) {
        String name = namesByClass.get(messageClass);
        if (name != null) {
            return name;
        }

        return annotations(messageClass).map(AsMessage::serializedTypeName).filter(typeName -> !typeName.isEmpty()).findFirst().orElse(messageClass.getName());
    }

    /** Returns the class for a type name received from a transport, without initializing it. */
    public Class<?> classOf(String name) {
        Class<?> type = classesByName.get(name);
        if (type != null) {
            return type;
        }
        try {
            type = Class.forName(name, false, classLoader);
        } catch (ClassNotFoundException | LinkageError e) {
            throw new MessageDecodingFailedException("The message type \"%s\" does not exist.".formatted(name), e);
        }
        Class<?> candidate = type;
        if (!classesByName.containsValue(type) && annotations(type).findAny().isEmpty() && allowed.stream().noneMatch(predicate -> predicate.test(candidate))) {
            throw new MessageDecodingFailedException("The message type \"%s\" is not allowed: annotate it with @AsMessage, or allow the class or its package in the serializer.".formatted(name), null);
        }

        return type;
    }

    private static Stream<AsMessage> annotations(Class<?> messageClass) {
        return ClassHierarchy.of(messageClass).stream().map(type -> type.getDeclaredAnnotation(AsMessage.class)).filter(Objects::nonNull);
    }

    public static final class Builder {

        private final Map<String, Class<?>> classesByName = new LinkedHashMap<>();
        private final Map<Class<?>, String> namesByClass = new LinkedHashMap<>();
        private final List<Predicate<Class<?>>> allowed = new ArrayList<>();
        private ClassLoader classLoader = Objects.requireNonNullElse(Thread.currentThread().getContextClassLoader(), MessageTypes.class.getClassLoader());

        private Builder() {
        }

        /** Allows message classes, under their class name and the names of their {@link AsMessage} annotation. */
        public Builder register(Class<?>... messageClasses) {
            for (Class<?> messageClass : messageClasses) {
                classesByName.put(messageClass.getName(), messageClass);
                AsMessage annotation = messageClass.getDeclaredAnnotation(AsMessage.class);
                if (annotation != null) {
                    List.of(annotation.serializedTypeNameAliases()).forEach(alias -> claim(alias, messageClass));
                    if (!annotation.serializedTypeName().isEmpty()) {
                        claim(annotation.serializedTypeName(), messageClass);
                    }
                }
            }

            return this;
        }

        /**
         * Allows a message class under a type name.
         *
         * <p>Several names can map to the same class, so that messages already sent under an old name keep decoding: the last one is sent.
         */
        public Builder map(String name, Class<?> messageClass) {
            claim(name, messageClass);
            namesByClass.put(messageClass, name);

            return this;
        }

        /** Allows the classes of a package and of its subpackages. */
        public Builder allowPackage(String packageName) {
            return allowIf(type -> type.getName().startsWith(packageName + "."));
        }

        public Builder allowIf(Predicate<Class<?>> predicate) {
            allowed.add(predicate);

            return this;
        }

        public Builder classLoader(ClassLoader classLoader) {
            this.classLoader = classLoader;

            return this;
        }

        public MessageTypes build() {
            return new MessageTypes(this);
        }

        private void claim(String name, Class<?> messageClass) {
            Class<?> previous = classesByName.put(name, messageClass);
            if (previous != null && previous != messageClass) {
                throw new LogicException("The message type name \"%s\" is used by both \"%s\" and \"%s\".".formatted(name, previous.getName(), messageClass.getName()));
            }
        }
    }
}
