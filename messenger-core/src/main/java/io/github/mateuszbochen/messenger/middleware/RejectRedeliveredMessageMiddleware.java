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
import io.github.mateuszbochen.messenger.exception.RejectRedeliveredMessageException;
import io.github.mateuszbochen.messenger.stamp.TransportRedeliveredStamp;

/**
 * Throws a {@link RejectRedeliveredMessageException} when the broker delivered the message before.
 *
 * <p>Brokers redeliver messages when they do not get acknowledged or rejected. This can happen when the connection times out or the process
 * crashes. When such errors happen again while handling the redelivered message, the message would get redelivered again and again. The purpose
 * of this middleware is to prevent infinite redelivery loops and to unblock the queue by republishing the redelivered messages as retries with
 * a retry limit and potential delay. Only the transports that add a {@link TransportRedeliveredStamp} are concerned.
 */
public class RejectRedeliveredMessageMiddleware implements Middleware {

    @Override
    public Envelope handle(Envelope envelope, MiddlewareStack stack) {
        if (envelope.has(TransportRedeliveredStamp.class)) {
            throw new RejectRedeliveredMessageException("Redelivered message detected that will be rejected and trigger the retry logic.");
        }

        return stack.next().handle(envelope, stack);
    }
}
