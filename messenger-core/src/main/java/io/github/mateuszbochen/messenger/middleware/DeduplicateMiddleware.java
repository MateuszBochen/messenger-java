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
import io.github.mateuszbochen.messenger.lock.LockStore;
import io.github.mateuszbochen.messenger.stamp.BatchStamp;
import io.github.mateuszbochen.messenger.stamp.DeduplicateStamp;
import io.github.mateuszbochen.messenger.stamp.OutboxStamp;
import io.github.mateuszbochen.messenger.stamp.ReceivedStamp;
import io.github.mateuszbochen.messenger.stamp.RedispatchStamp;
import io.github.mateuszbochen.messenger.stamp.SentStamp;
import io.github.mateuszbochen.messenger.stamp.TrustStamp;
import io.github.mateuszbochen.messenger.util.Hashing;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Drops a message whose {@link DeduplicateStamp} has the same key as a message that is still pending. */
public final class DeduplicateMiddleware implements Middleware {

    private static final Logger LOGGER = LoggerFactory.getLogger(DeduplicateMiddleware.class);

    private final LockStore lockStore;

    public DeduplicateMiddleware(LockStore lockStore) {
        this.lockStore = lockStore;
    }

    @Override
    public Envelope handle(Envelope envelope, MiddlewareStack stack) {
        DeduplicateStamp stamp = envelope.last(DeduplicateStamp.class);
        if (stamp == null) {
            return stack.next().handle(envelope, stack);
        }

        ReceivedStamp receivedStamp = envelope.last(ReceivedStamp.class);
        boolean isRedispatch = receivedStamp != null && envelope.has(RedispatchStamp.class) && TrustStamp.isExplicitlyTrusted(envelope);
        boolean acquired = receivedStamp == null || isRedispatch;
        boolean isStoredInOutbox = false;
        int sentStamps = envelope.all(SentStamp.class).size();

        if (acquired) {
            // a stamp that is dispatched again needs a new token, or it would own the lock of the first message
            stamp = stamp.withToken(Hashing.randomId());
            envelope = envelope.withoutAll(DeduplicateStamp.class).with(stamp);
            if (!lockStore.acquire(stamp.key(), stamp.token(), stamp.ttl())) {
                LOGGER.debug("Dropping message {}: another one with the deduplication key \"{}\" is pending", envelope.getMessage().getClass().getName(), stamp.key());

                return envelope;
            }
        } else {
            OutboxStamp outboxStamp = envelope.last(OutboxStamp.class);
            isStoredInOutbox = outboxStamp != null && !outboxStamp.transportName().equals(receivedStamp.transportName());
            if (!isStoredInOutbox && stamp.onlyDeduplicateInQueue()) {
                release(stamp);
            }
        }

        try {
            envelope = stack.next().handle(envelope, stack);
        } catch (Throwable e) {
            if (acquired) {
                try {
                    release(stamp);
                } catch (RuntimeException releaseFailure) {
                    e.addSuppressed(releaseFailure);
                }
            }
            throw e;
        }

        BatchStamp batchStamp = envelope.last(BatchStamp.class);
        if (acquired && batchStamp != null) {
            DeduplicateStamp batched = stamp;
            batchStamp.onFailure(e -> release(batched));
        }
        if (isRedispatch) {
            // SendMessageMiddleware removes this stamp from the messages it sends, so a message that keeps it was handled in this process
            if (envelope.has(RedispatchStamp.class)) {
                release(stamp);
            }
        } else if (isStoredInOutbox) {
            // a message that the outbox forwarded still waits in its target transport
            if (sentStamps == envelope.all(SentStamp.class).size()) {
                release(stamp);
            }
        } else if (envelope.has(ReceivedStamp.class) && !stamp.onlyDeduplicateInQueue()) {
            release(stamp);
        }

        return envelope;
    }

    private void release(DeduplicateStamp stamp) {
        if (stamp.token() != null) {
            lockStore.release(stamp.key(), stamp.token());
        }
    }
}
