/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.stamp;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.handler.HandlerDescriptor;

import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Gives batch handlers the means to ack and nack a message on their own. */
public final class AckStamp implements NonSendableStamp {

    private final BiConsumer<Envelope, Throwable> ack;
    private final Consumer<HandlerDescriptor> deferFlush;

    public AckStamp(BiConsumer<Envelope, Throwable> ack) {
        this(ack, null);
    }

    /** @param deferFlush asks to flush the batch handler in a dispatch of its own, right after the dispatch of the message; can be null */
    public AckStamp(BiConsumer<Envelope, Throwable> ack, Consumer<HandlerDescriptor> deferFlush) {
        this.ack = ack;
        this.deferFlush = deferFlush;
    }

    /** @param error the failure of the message, or null when it was handled */
    public void ack(Envelope envelope, Throwable error) {
        ack.accept(envelope, error);
    }

    /**
     * Asks to flush the batch handler in a dispatch of its own, right after the dispatch of the message.
     *
     * @return whether the batch handler will be flushed, false when it should flush the batch now
     */
    public boolean deferFlush(HandlerDescriptor handlerDescriptor) {
        if (deferFlush == null) {
            return false;
        }
        deferFlush.accept(handlerDescriptor);

        return true;
    }
}
