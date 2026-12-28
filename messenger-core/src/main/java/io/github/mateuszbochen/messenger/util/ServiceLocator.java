/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.util;

import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;

import java.util.Collections;
import java.util.Map;
import java.util.Set;

/** Finds services by name. */
public interface ServiceLocator<T> {

    boolean has(String name);

    /** @throws InvalidArgumentException when there is no such service */
    T get(String name);

    Set<String> names();

    /** Returns a locator that reads the given map. The map is not copied, so services added to it later are found too. */
    static <T> ServiceLocator<T> of(Map<String, ? extends T> services) {
        return new ServiceLocator<>() {
            @Override
            public boolean has(String name) {
                return services.containsKey(name);
            }

            @Override
            public T get(String name) {
                T service = services.get(name);
                if (service == null) {
                    throw new InvalidArgumentException("Service \"%s\" does not exist. Available services are: \"%s\".".formatted(name, String.join("\", \"", names())));
                }

                return service;
            }

            @Override
            public Set<String> names() {
                return Collections.unmodifiableSet(services.keySet());
            }
        };
    }

    static <T> ServiceLocator<T> empty() {
        return of(Map.of());
    }
}
