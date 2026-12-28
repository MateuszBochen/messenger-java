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

import io.github.mateuszbochen.messenger.annotation.AsMessageMiddleware;
import io.github.mateuszbochen.messenger.exception.LogicException;
import io.github.mateuszbochen.messenger.middleware.LoggingMiddleware;
import io.github.mateuszbochen.messenger.middleware.Middleware;
import io.github.mateuszbochen.messenger.middleware.Stopwatch;
import io.github.mateuszbochen.messenger.middleware.TraceableMiddleware;
import io.github.mateuszbochen.messenger.middleware.ValidationMiddleware;
import io.github.mateuszbochen.messenger.util.ConstraintSorter;
import jakarta.validation.Validator;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** Creates the middleware of a bus, in order. */
class MiddlewareFactory {

    private final ConfigurableListableBeanFactory beanFactory;
    private final String busName;
    private final MessengerProperties.Bus bus;

    /** The middleware that run before and after the ones of the application. */
    static final class Defaults {

        private final List<Middleware> before = new ArrayList<>();
        private final List<Middleware> after = new ArrayList<>();

        void before(Middleware middleware) {
            before.add(middleware);
        }

        void after(Middleware middleware) {
            after.add(middleware);
        }
    }

    private record Annotated(Middleware middleware, Class<?> type, AsMessageMiddleware annotation) {
    }

    MiddlewareFactory(ConfigurableListableBeanFactory beanFactory, String busName, MessengerProperties.Bus bus) {
        this.beanFactory = beanFactory;
        this.busName = busName;
        this.bus = bus;
    }

    List<Middleware> create(Consumer<Defaults> addDefaults) {
        Defaults defaults = new Defaults();
        if (bus.defaultMiddleware().enabled()) {
            addDefaults.accept(defaults);
        }
        List<Middleware> middleware = new ArrayList<>(defaults.before);
        bus.middleware().forEach(name -> middleware.add(createConfigured(name)));
        List<Annotated> annotated = findAnnotated();
        middleware.addAll(annotated.stream().map(Annotated::middleware).toList());
        middleware.addAll(defaults.after);
        annotated.forEach(item -> move(item, middleware));

        Stopwatch stopwatch = beanFactory.getBeanProvider(Stopwatch.class).getIfAvailable();
        if (stopwatch != null) {
            middleware.add(0, new TraceableMiddleware(stopwatch, busName));
        }

        return middleware;
    }

    private Middleware createConfigured(String name) {
        if (name.equals("validation")) {
            return OptionalMiddleware.validation(beanFactory);
        }
        if (name.equals("transaction") || name.startsWith("transaction:")) {
            return OptionalMiddleware.transaction(beanFactory, name.equals("transaction") ? null : name.substring("transaction:".length()));
        }
        if (name.equals("logging")) {
            return new LoggingMiddleware();
        }
        if (!beanFactory.containsBean(name)) {
            throw new LogicException("Invalid Messenger configuration: the middleware \"%s\" of the \"%s\" bus is neither \"validation\", \"transaction\", \"logging\" nor the name of a bean.".formatted(name, busName));
        }

        return beanFactory.getBean(name, Middleware.class);
    }

    /** Finds the annotated beans that the configuration does not list already, sorted by the constraints they have on each other. */
    private List<Annotated> findAnnotated() {
        List<ConstraintSorter.Item<Annotated>> items = new ArrayList<>();
        beanFactory.getBeansOfType(Middleware.class).forEach((name, middleware) -> {
            AsMessageMiddleware annotation = beanFactory.findAnnotationOnBean(name, AsMessageMiddleware.class);
            if (annotation == null || bus.middleware().contains(name) || !annotation.bus().equals("*") && !annotation.bus().equals(busName)) {
                return;
            }
            Class<?> type = AopUtils.getTargetClass(middleware);
            items.add(new ConstraintSorter.Item<>(new Annotated(middleware, type, annotation), Set.of(type.getName()), names(annotation.before()), names(annotation.after())));
        });

        return ConstraintSorter.sort(items);
    }

    private static List<String> names(Class<?>[] types) {
        return Arrays.stream(types).map(Class::getName).toList();
    }

    /** Moves a middleware as little as needed to respect its constraints, without moving the other ones. */
    private void move(Annotated item, List<Middleware> middleware) {
        int position = middleware.indexOf(item.middleware());
        middleware.remove(position);
        int first = 0;
        int last = middleware.size();
        for (int i = 0; i < middleware.size(); i++) {
            Class<?> type = AopUtils.getTargetClass(middleware.get(i));
            if (List.of(item.annotation().after()).contains(type)) {
                first = i + 1;
            }
            if (last == middleware.size() && List.of(item.annotation().before()).contains(type)) {
                last = i;
            }
        }
        if (first > last) {
            throw new LogicException("Cannot order the middleware of the \"%s\" bus: the \"before\" and \"after\" constraints of \"%s\" contradict each other.".formatted(busName, item.type().getName()));
        }
        middleware.add(Math.max(first, Math.min(last, position)), item.middleware());
    }

    /** Keeps the classes of the optional dependencies apart, so that they load only when a bus uses them. */
    private static final class OptionalMiddleware {

        static Middleware validation(BeanFactory beanFactory) {
            return new ValidationMiddleware(beanFactory.getBean(Validator.class));
        }

        static Middleware transaction(BeanFactory beanFactory, String transactionManager) {
            return new TransactionMiddleware(transactionManager == null ? beanFactory.getBean(PlatformTransactionManager.class) : beanFactory.getBean(transactionManager, PlatformTransactionManager.class));
        }
    }
}
