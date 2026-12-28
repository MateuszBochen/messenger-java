/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.event;

import java.util.function.Consumer;

/** Collects event listeners. */
public interface ListenerRegistry {

    /**
     * Adds a listener for the events of a type and of its subtypes.
     *
     * @param priority higher comes first; listeners with the same priority are called in the order they were added
     */
    <E> void addListener(Class<E> eventType, int priority, Consumer<? super E> listener);

    default <E> void addListener(Class<E> eventType, Consumer<? super E> listener) {
        addListener(eventType, 0, listener);
    }

    default void addSubscriber(EventSubscriber subscriber) {
        subscriber.subscribe(this);
    }
}
