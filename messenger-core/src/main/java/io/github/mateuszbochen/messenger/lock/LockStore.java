/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.lock;

import java.time.Duration;

/**
 * Stores the locks that deduplicate messages.
 *
 * <p>The process that acquires a lock is usually not the one that releases it, so the store must be shared between
 * the processes that dispatch messages and the workers. The token travels with the message, in its {@code DeduplicateStamp}.
 */
public interface LockStore {

    /**
     * Acquires a lock.
     *
     * @param ttl how long the lock is held at most, or null when it never expires
     *
     * @return false when another token holds the lock
     */
    boolean acquire(String key, String token, Duration ttl);

    /** Releases a lock. Does nothing when the lock is not held by this token. */
    void release(String key, String token);
}
