/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.middleware;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.stamp.ReceivedStamp;
import io.github.mateuszbochen.messenger.stamp.SentToFailureTransportStamp;

import java.util.Collection;
import java.util.Set;

/** Marks the messages received from a failure transport as received from their original transport, so that they are handled as they first were. */
public class FailedMessageProcessingMiddleware implements Middleware {

    private final Set<String> failureTransportNames;

    /** @param failureTransportNames only the messages received from these transports can tell their original transport */
    public FailedMessageProcessingMiddleware(Collection<String> failureTransportNames) {
        this.failureTransportNames = Set.copyOf(failureTransportNames);
    }

    @Override
    public Envelope handle(Envelope envelope, MiddlewareStack stack) {
        ReceivedStamp receivedStamp = envelope.last(ReceivedStamp.class);
        SentToFailureTransportStamp failureStamp = envelope.last(SentToFailureTransportStamp.class);
        if (receivedStamp != null && failureStamp != null && failureTransportNames.contains(receivedStamp.transportName())) {
            envelope = envelope.with(new ReceivedStamp(failureStamp.originalReceiverName()));
        }

        return stack.next().handle(envelope, stack);
    }
}
