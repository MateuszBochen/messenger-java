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
import io.github.mateuszbochen.messenger.MessageBus;
import io.github.mateuszbochen.messenger.failure.FailureMessageDispatcher;
import io.github.mateuszbochen.messenger.stamp.BatchStamp;
import io.github.mateuszbochen.messenger.stamp.ReceivedStamp;

/**
 * Dispatches the failure message of a message whose synchronous handling throws, then rethrows the exception.
 *
 * <p>It also dispatches, first, the failure messages of the delayed messages that failed in their handlers, since they fail the message that
 * dispatched them. A message received from a transport is skipped: the worker decides when it fails for good, and
 * {@code DispatchOnFailureListener} dispatches the failure messages then.
 *
 * <p>This middleware must run before {@link DispatchAfterCurrentBusMiddleware}, so that the failure of a delayed message reaches it once, as
 * the failure of the message that dispatched it. It should run before the middleware that opens a transaction, so that the failure message
 * is dispatched once the transaction was rolled back.
 */
public final class DispatchOnFailureMiddleware implements Middleware {

    private final MessageBus bus;

    public DispatchOnFailureMiddleware(MessageBus bus) {
        this.bus = bus;
    }

    @Override
    public Envelope handle(Envelope envelope, MiddlewareStack stack) {
        if (envelope.has(ReceivedStamp.class)) {
            return stack.next().handle(envelope, stack);
        }
        Envelope returnedEnvelope;
        try {
            returnedEnvelope = stack.next().handle(envelope, stack);
        } catch (Throwable e) {
            FailureMessageDispatcher.dispatch(bus, envelope, e);
            throw e;
        }
        BatchStamp batchStamp = returnedEnvelope.last(BatchStamp.class);
        if (batchStamp != null) {
            batchStamp.onFailure(e -> {
                if (e != null) {
                    FailureMessageDispatcher.dispatch(bus, envelope, e);
                }
            });
        }

        return returnedEnvelope;
    }
}
