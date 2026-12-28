/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.listener;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.event.EventSubscriber;
import io.github.mateuszbochen.messenger.event.ListenerRegistry;
import io.github.mateuszbochen.messenger.event.SyncMessageFailedEvent;
import io.github.mateuszbochen.messenger.event.WorkerMessageFailedEvent;
import io.github.mateuszbochen.messenger.lock.LockStore;
import io.github.mateuszbochen.messenger.stamp.DeduplicateStamp;
import io.github.mateuszbochen.messenger.stamp.OutboxStamp;

/**
 * Releases the deduplication lock when a handled message definitively fails.
 *
 * <p>{@code DeduplicateMiddleware} keeps the lock held when a handler throws, so that a message still being retried cannot be enqueued
 * again. Once the retry flow has decided not to retry, the lock must be released to unblock future messages sharing the same key.
 *
 * <p>Caveat: a message moved to a failure transport and later replayed will not be deduplicated against a parallel dispatch of the same
 * key, since the lock is released here.
 */
public final class ReleaseDeduplicationLockOnFailureListener implements EventSubscriber {

    private final LockStore lockStore;

    public ReleaseDeduplicationLockOnFailureListener(LockStore lockStore) {
        this.lockStore = lockStore;
    }

    @Override
    public void subscribe(ListenerRegistry registry) {
        registry.addListener(WorkerMessageFailedEvent.class, 0, event -> onMessageFailed(event.getEnvelope(), event.willRetry()));
        // a sync transport that has a failure transport doesn't throw
        registry.addListener(SyncMessageFailedEvent.class, 0, event -> onMessageFailed(event.envelope(), event.willRetry()));
    }

    private void onMessageFailed(Envelope envelope, boolean willRetry) {
        DeduplicateStamp stamp = envelope.last(DeduplicateStamp.class);
        if (willRetry || stamp == null || stamp.token() == null) {
            return;
        }
        // the lock is already released, except when the message could not be forwarded from its outbox
        if (stamp.onlyDeduplicateInQueue() && !envelope.has(OutboxStamp.class)) {
            return;
        }
        lockStore.release(stamp.key(), stamp.token());
    }
}
