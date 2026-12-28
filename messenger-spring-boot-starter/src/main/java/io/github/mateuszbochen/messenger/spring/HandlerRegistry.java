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

import io.github.mateuszbochen.messenger.annotation.AsMessageHandler;
import io.github.mateuszbochen.messenger.exception.LogicException;
import io.github.mateuszbochen.messenger.handler.HandlerDescriptor;
import io.github.mateuszbochen.messenger.handler.HandlerOptions;
import io.github.mateuszbochen.messenger.handler.HandlerRegistration;
import io.github.mateuszbochen.messenger.handler.MessageHandler;
import io.github.mateuszbochen.messenger.util.ClassHierarchy;
import io.github.mateuszbochen.messenger.util.ConstraintSorter;
import org.springframework.aop.framework.AopProxyUtils;
import org.springframework.aop.framework.autoproxy.AutoProxyUtils;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.BeanFactoryUtils;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.core.MethodIntrospector;
import org.springframework.util.ClassUtils;
import org.springframework.util.ReflectionUtils;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** The handlers found in the beans of the application. */
final class HandlerRegistry {

    private record Entry(String beanName, Class<?> messageType, HandlerDescriptor descriptor) {
    }

    private final Map<String, Map<String, List<HandlerDescriptor>>> byBus = new LinkedHashMap<>();
    private final List<Entry> entries;

    private HandlerRegistry(List<Entry> entries, Set<String> busNames) {
        this.entries = entries;
        for (Entry entry : entries) {
            String bus = entry.descriptor().getOptions().bus();
            if (bus != null && !busNames.contains(bus)) {
                throw new LogicException("Invalid handler \"%s\": the bus \"%s\" does not exist (known ones are: \"%s\").".formatted(entry.beanName(), bus, String.join("\", \"", busNames)));
            }
        }
        for (String bus : busNames) {
            Map<String, List<Entry>> byType = new LinkedHashMap<>();
            for (Entry entry : entries) {
                String handlerBus = entry.descriptor().getOptions().bus();
                if (handlerBus == null || handlerBus.equals(bus)) {
                    byType.computeIfAbsent(entry.messageType() == Object.class ? "*" : entry.messageType().getName(), key -> new ArrayList<>()).add(entry);
                }
            }
            Map<String, List<HandlerDescriptor>> sorted = new LinkedHashMap<>();
            byType.forEach((type, handlers) -> sorted.put(type, sort(handlers)));
            byBus.put(bus, sorted);
        }
    }

    static HandlerRegistry discover(ConfigurableListableBeanFactory beanFactory, Set<String> busNames) {
        List<Entry> entries = new ArrayList<>();
        for (String beanName : BeanFactoryUtils.beanNamesForTypeIncludingAncestors(beanFactory, Object.class, true, false)) {
            if (beanName.startsWith("scopedTarget.") || !beanFactory.containsBeanDefinition(beanName)) {
                continue;
            }
            Class<?> type = AutoProxyUtils.determineTargetClass(beanFactory, beanName);
            if (type != null && isHandler(type)) {
                discover(beanFactory, beanName, entries);
            }
        }

        return new HandlerRegistry(distinguish(entries), busNames);
    }

    private static boolean isHandler(Class<?> type) {
        return MessageHandler.class.isAssignableFrom(type) || type.getAnnotationsByType(AsMessageHandler.class).length > 0 || !annotatedMethods(type).isEmpty();
    }

    private static Set<Method> annotatedMethods(Class<?> type) {
        return type.getName().startsWith("java.") ? Set.of()
            : MethodIntrospector.selectMethods(type, (ReflectionUtils.MethodFilter) method -> method.getAnnotationsByType(AsMessageHandler.class).length > 0);
    }

    private static void discover(ConfigurableListableBeanFactory beanFactory, String beanName, List<Entry> entries) {
        Object bean = beanFactory.getBean(beanName);
        Class<?> type = AopUtils.isAopProxy(bean) ? AopProxyUtils.ultimateTargetClass(bean) : ClassUtils.getUserClass(bean);
        if (bean instanceof MessageHandler<?, ?> handler && type.getAnnotationsByType(AsMessageHandler.class).length == 0
            && ClassHierarchy.resolveTypeArgument(type, MessageHandler.class, 0) == null) {
            // the class of a lambda says nothing, but the method that creates the bean does
            Class<?> messageType = beanFactory.getMergedBeanDefinition(beanName).getResolvableType().as(MessageHandler.class).getGeneric(0).resolve();
            if (messageType == null) {
                throw new LogicException("Invalid handler \"%s\": the message type cannot be guessed, declare the bean as a MessageHandler<TheMessage, ?>.".formatted(beanName));
            }
            entries.add(new Entry(beanName, messageType, HandlerDescriptor.of(beanName, handler, HandlerOptions.DEFAULTS)));

            return;
        }
        if (AopUtils.isAopProxy(bean)) {
            checkProxy(beanName, bean, type);
        }
        for (HandlerRegistration registration : HandlerRegistration.discover(bean, type)) {
            entries.add(new Entry(beanName, registration.messageType(), registration.descriptor()));
        }
    }

    /** A method that a proxy does not intercept would run on the proxy itself, whose fields are not set. */
    private static void checkProxy(String beanName, Object bean, Class<?> type) {
        for (Method method : annotatedMethods(type)) {
            if (AopUtils.isJdkDynamicProxy(bean) || Modifier.isPrivate(method.getModifiers()) || Modifier.isFinal(method.getModifiers())) {
                throw new LogicException("Invalid handler \"%s\": the method \"%s()\" cannot be called through the proxy of the bean. Make it neither private nor final, and proxy the class rather than its interfaces."
                    .formatted(beanName, method.getName()));
            }
        }
    }

    /** Adds the name of the bean to the handlers that several beans of the same class share, as names identify the handlers that succeeded. */
    private static List<Entry> distinguish(List<Entry> entries) {
        Map<String, Set<String>> beansByName = new HashMap<>();
        entries.forEach(entry -> beansByName.computeIfAbsent(entry.descriptor().getName(), key -> new HashSet<>()).add(entry.beanName()));

        return entries.stream().map(entry -> beansByName.get(entry.descriptor().getName()).size() == 1 ? entry
            : new Entry(entry.beanName(), entry.messageType(), entry.descriptor().withOptions(entry.descriptor().getOptions().withAlias(entry.beanName())))).toList();
    }

    private static List<HandlerDescriptor> sort(List<Entry> entries) {
        return ConstraintSorter.sort(entries.stream().sorted(Comparator.comparingInt(entry -> -entry.descriptor().getOptions().priority())).map(entry -> {
            HandlerDescriptor descriptor = entry.descriptor();
            String name = descriptor.getName();
            Set<String> names = new LinkedHashSet<>(List.of(name, entry.beanName()));
            String className = name.replaceFirst("(::.*)?(@.*)?$", "");
            names.add(className);
            if (name.contains("::")) {
                String method = name.replaceFirst("^.*?::", "").replaceFirst("@.*$", "");
                names.add(className + "::" + method);
                names.add(entry.beanName() + "::" + method);
            }

            return new ConstraintSorter.Item<>(descriptor, names, descriptor.getOptions().before(), descriptor.getOptions().after());
        }).toList());
    }

    void validateTransports(Map<String, MessengerProperties.Transport> transports) {
        for (Entry entry : entries) {
            String name = entry.descriptor().getOptions().transport();
            if (name == null) {
                continue;
            }
            MessengerProperties.Transport transport = transports.get(name);
            if (entry.messageType() == Object.class) {
                throw new LogicException("Invalid handler \"%s\": the \"transport\" option cannot be used by a handler of all messages.".formatted(entry.beanName()));
            }
            if (transport == null) {
                throw new LogicException("Invalid handler \"%s\": \"%s\" is not a configured transport (known ones are: \"%s\").".formatted(entry.beanName(), name, String.join("\", \"", transports.keySet())));
            }
            if (entry.descriptor().getOptions().sign() && !transport.sign() && !transport.dsn().startsWith("sync://")) {
                throw new LogicException("Invalid handler \"%s\": it requires a signature, so the \"%s\" transport must sign every message.".formatted(entry.beanName(), name));
            }
        }
    }

    Map<String, List<HandlerDescriptor>> ofBus(String name) {
        return byBus.get(name);
    }

    Map<String, Map<String, List<HandlerDescriptor>>> byBus() {
        return byBus;
    }

    Set<Class<?>> messageTypes() {
        return entries.stream().map(Entry::messageType).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /** Returns the transports that handlers ask for, by message type. */
    Map<Class<?>, Set<String>> transports() {
        Map<Class<?>, Set<String>> transports = new LinkedHashMap<>();
        entries.stream().filter(entry -> entry.descriptor().getOptions().transport() != null)
            .forEach(entry -> transports.computeIfAbsent(entry.messageType(), key -> new LinkedHashSet<>()).add(entry.descriptor().getOptions().transport()));

        return transports;
    }
}
