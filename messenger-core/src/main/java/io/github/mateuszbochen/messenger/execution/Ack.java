/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.execution;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.exception.HandlerFailedException;
import io.github.mateuszbochen.messenger.exception.MessengerException;
import io.github.mateuszbochen.messenger.stamp.HandledStamp;

import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * The outcome of a message, or of one of its batch handlers.
 *
 * @param error    the failure, or null when the message was handled
 * @param combiner joins this outcome with the ones of the other batch handlers of the message: it returns null while some are missing or when
 *                 the message already has its outcome. Null when there is nothing to join.
 */
public record Ack(Envelope envelope, Throwable error, UnaryOperator<Ack> combiner) {

    /** Returns the outcome of the message, or null when it is not known yet or was given already. */
    public Ack combine() {
        return combiner == null ? this : combiner.apply(this);
    }

    /**
     * Internal: turns the success of a batch handler into a failure, when the dispatch that flushed the batch failed: what the batch did may have been undone.
     */
    public Ack failBecauseOfFlushingDispatch() {
        HandledStamp stamp = envelope.last(HandledStamp.class);
        if (error != null || stamp == null) {
            return this;
        }
        List<HandledStamp> stamps = envelope.all(HandledStamp.class);
        Envelope failed = envelope.withoutAll(HandledStamp.class).with(stamps.subList(0, stamps.size() - 1));
        MessengerException cause = new MessengerException("The batch of \"%s\" was flushed during the dispatch of another message, and that dispatch failed.".formatted(stamp.handlerName()));

        return new Ack(failed, new HandlerFailedException(failed, Map.of(stamp.handlerName(), cause)), combiner);
    }
}
