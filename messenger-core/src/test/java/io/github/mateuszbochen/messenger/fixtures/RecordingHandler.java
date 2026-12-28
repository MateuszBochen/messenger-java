/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.fixtures;

import io.github.mateuszbochen.messenger.handler.MessageHandler;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/** Remembers the handled messages, and fails as many times as asked. */
public class RecordingHandler implements MessageHandler<Object, Object> {

    public final List<Object> handled = new CopyOnWriteArrayList<>();
    private final AtomicInteger failures;
    private final Supplier<? extends Exception> exception;

    public RecordingHandler() {
        this(0, () -> null);
    }

    public RecordingHandler(int failures, Supplier<? extends Exception> exception) {
        this.failures = new AtomicInteger(failures);
        this.exception = exception;
    }

    @Override
    public Object handle(Object message) throws Exception {
        handled.add(message);
        if (failures.getAndDecrement() > 0) {
            throw exception.get();
        }

        return "result";
    }
}
