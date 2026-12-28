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

/** Dispatches the events of the buses and of the workers. */
public interface EventDispatcher {

    /** Calls the listeners of the event, and returns the event. */
    <E> E dispatch(E event);

    /** Returns a dispatcher without listeners. */
    static EventDispatcher none() {
        return new EventDispatcher() {
            @Override
            public <E> E dispatch(E event) {
                return event;
            }
        };
    }
}
