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
import java.time.Instant;
import java.time.InstantSource;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Keeps the locks in the memory of this process: use it for tests, or when the workers run inside the application. */
public final class InMemoryLockStore implements LockStore {

    private record Held(String token, Instant expiresAt) {
    }

    private final Map<String, Held> locks = new ConcurrentHashMap<>();
    private final InstantSource clock;

    public InMemoryLockStore() {
        this(InstantSource.system());
    }

    public InMemoryLockStore(InstantSource clock) {
        this.clock = clock;
    }

    @Override
    public boolean acquire(String key, String token, Duration ttl) {
        Instant now = clock.instant();
        Held mine = new Held(token, ttl == null ? null : now.plus(ttl));

        return locks.compute(key, (k, held) ->
            held == null || held.token().equals(token) || held.expiresAt() != null && !now.isBefore(held.expiresAt()) ? mine : held
        ) == mine;
    }

    @Override
    public void release(String key, String token) {
        locks.computeIfPresent(key, (k, held) -> held.token().equals(token) ? null : held);
    }
}
