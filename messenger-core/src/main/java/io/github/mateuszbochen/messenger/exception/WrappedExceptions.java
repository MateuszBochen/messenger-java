/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.exception;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Exception that holds multiple exceptions thrown by one or more handlers and/or messages. */
public interface WrappedExceptions {

    /** Returns the exceptions, by name of the handler that threw them when it is known. */
    Map<String, Throwable> getWrappedExceptions();

    /**
     * Returns the exceptions of a type.
     *
     * @param recursive whether to look into the wrapped exceptions that wrap others
     */
    default <T> List<T> getWrappedExceptions(Class<T> type, boolean recursive) {
        List<T> found = new ArrayList<>();
        for (Throwable exception : getWrappedExceptions().values()) {
            if (recursive && exception instanceof WrappedExceptions wrapped) {
                found.addAll(wrapped.getWrappedExceptions(type, true));
            } else if (type.isInstance(exception)) {
                found.add(type.cast(exception));
            }
        }

        return found;
    }
}
