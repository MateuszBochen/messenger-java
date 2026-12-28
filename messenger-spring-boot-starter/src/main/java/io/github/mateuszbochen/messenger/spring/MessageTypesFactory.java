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

import io.github.mateuszbochen.messenger.annotation.AsMessage;
import io.github.mateuszbochen.messenger.transport.serialization.MessageTypes;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfigurationPackages;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.env.Environment;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.util.ClassUtils;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Decides which message classes can be decoded. */
class MessageTypesFactory {

    private final ConfigurableListableBeanFactory beanFactory;
    private final List<String> allowedPackages;

    MessageTypesFactory(ConfigurableListableBeanFactory beanFactory, List<String> allowedPackages) {
        this.beanFactory = beanFactory;
        this.allowedPackages = allowedPackages;
    }

    MessageTypes create(Set<Class<?>> handledTypes, Set<String> routedTypes) {
        ClassLoader classLoader = beanFactory.getBeanClassLoader();
        MessageTypes.Builder builder = MessageTypes.builder().classLoader(classLoader);

        Set<String> packages = new LinkedHashSet<>(allowedPackages);
        allowedPackages.forEach(builder::allowPackage);
        if (AutoConfigurationPackages.has(beanFactory)) {
            packages.addAll(AutoConfigurationPackages.get(beanFactory));
        }
        // the names given by the annotation can only be resolved when the classes are known
        annotatedClasses(packages).forEach(builder::register);

        Set<Class<?>> types = new LinkedHashSet<>(handledTypes);
        for (String type : routedTypes) {
            if (type.endsWith(".*")) {
                builder.allowPackage(type.substring(0, type.length() - 2));
            } else if (!type.equals("*")) {
                types.add(ClassUtils.resolveClassName(type, classLoader));
            }
        }
        // the application sends or handles these types and their subclasses, except the ones too general to say anything about messages
        List<Class<?>> known = types.stream().filter(type -> !isPlatformClass(type)).toList();
        known.forEach(builder::register);
        builder.allowIf(candidate -> !isPlatformClass(candidate) && known.stream().anyMatch(type -> type.isAssignableFrom(candidate)));
        beanFactory.getBeanProvider(MessageTypesCustomizer.class).orderedStream().forEach(customizer -> customizer.customize(builder));

        return builder.build();
    }

    private Set<Class<?>> annotatedClasses(Set<String> packages) {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false, beanFactory.getBean(Environment.class));
        scanner.addIncludeFilter(new AnnotationTypeFilter(AsMessage.class));
        Set<Class<?>> classes = new LinkedHashSet<>();
        for (String name : packages) {
            for (BeanDefinition definition : scanner.findCandidateComponents(name)) {
                classes.add(ClassUtils.resolveClassName(definition.getBeanClassName(), beanFactory.getBeanClassLoader()));
            }
        }

        return classes;
    }

    private static boolean isPlatformClass(Class<?> type) {
        return type.isPrimitive() || type.isArray() || type.getName().startsWith("java.") || type.getName().startsWith("javax.") || type.getName().startsWith("jakarta.");
    }
}
