/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.failure;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.stamp.RedeliveryStamp;

import java.time.Instant;
import java.util.function.Predicate;

/**
 * Selects failed messages by class name and by the time they failed. A null criterion selects all messages.
 *
 * @param messageClass the exact class name
 * @param failedAfter  inclusive
 * @param failedBefore inclusive
 */
public record FailedMessageFilter(String messageClass, Instant failedAfter, Instant failedBefore) implements Predicate<Envelope> {

    public static final FailedMessageFilter NONE = new FailedMessageFilter(null, null, null);

    public boolean isEmpty() {
        return messageClass == null && failedAfter == null && failedBefore == null;
    }

    @Override
    public boolean test(Envelope envelope) {
        if (messageClass != null && !messageClass.equals(envelope.getMessage().getClass().getName())) {
            return false;
        }
        if (failedAfter == null && failedBefore == null) {
            return true;
        }
        // messages that were never redelivered have no known failure time, so no time window can select them
        RedeliveryStamp stamp = envelope.last(RedeliveryStamp.class);

        return stamp != null && (failedAfter == null || !stamp.redeliveredAt().isBefore(failedAfter)) && (failedBefore == null || !stamp.redeliveredAt().isAfter(failedBefore));
    }
}
