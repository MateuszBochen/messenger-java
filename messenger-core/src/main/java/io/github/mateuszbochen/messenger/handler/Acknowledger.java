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

import io.github.mateuszbochen.messenger.exception.LogicException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.ref.Cleaner;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/** Tells the outcome of a message to the worker. Batch handlers must call it exactly once per message. */
public final class Acknowledger<R> {

    private static final Logger LOGGER = LoggerFactory.getLogger(Acknowledger.class);
    private static final Cleaner CLEANER = Cleaner.create();

    /** Reports the acknowledgers that were dropped without being called, whose messages are never settled. */
    private record LeakDetector(String handlerClass, AtomicBoolean called) implements Runnable {
        @Override
        public void run() {
            if (!called.get()) {
                LOGGER.error("The acknowledger was not called by the \"{}\" batch handler.", handlerClass);
            }
        }
    }

    private final String handlerClass;
    private final BiConsumer<Throwable, R> ack;
    private final BooleanSupplier deferFlush;
    private final AtomicBoolean called = new AtomicBoolean();
    private volatile boolean acknowledged;
    private volatile Throwable error;
    private volatile R result;

    public Acknowledger(String handlerClass) {
        this(handlerClass, null, null);
    }

    /**
     * @param ack        receives the error of the message or null, and the result; can be null
     * @param deferFlush asks to flush the batch handler in a dispatch of its own, and returns false when it should flush the batch now; can be null
     */
    public Acknowledger(String handlerClass, BiConsumer<Throwable, R> ack, BooleanSupplier deferFlush) {
        this.handlerClass = handlerClass;
        this.ack = ack;
        this.deferFlush = deferFlush;
        CLEANER.register(this, new LeakDetector(handlerClass, called));
    }

    public void ack() {
        ack(null);
    }

    public void ack(R result) {
        doAck(null, result);
    }

    public void nack(Throwable error) {
        doAck(Objects.requireNonNull(error), null);
    }

    public Throwable getError() {
        return error;
    }

    public R getResult() {
        return result;
    }

    public boolean isAcknowledged() {
        return acknowledged;
    }

    /**
     * Asks to flush the batch handler in a dispatch of its own, right after the dispatch of the message.
     *
     * <p>A batch handler can call this when its batch is full, so that processing the batch does not depend on the dispatch of the message
     * that filled it. Its {@code flush()} method is then called with {@code force} set to true.
     *
     * @return whether the batch handler will be flushed, false when it should flush the batch now
     */
    public boolean deferFlush() {
        return deferFlush != null && deferFlush.getAsBoolean();
    }

    private void doAck(Throwable error, R result) {
        if (!called.compareAndSet(false, true)) {
            throw new LogicException("The acknowledger cannot be called twice by the \"%s\" batch handler.".formatted(handlerClass));
        }
        this.error = error;
        this.result = result;
        try {
            if (ack != null) {
                ack.accept(error, result);
            }
        } finally {
            acknowledged = true;
        }
    }
}
