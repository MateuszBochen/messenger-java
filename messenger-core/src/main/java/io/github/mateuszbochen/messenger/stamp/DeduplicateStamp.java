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

import java.time.Duration;

/**
 * Carries a deduplication key alongside an envelope.
 *
 * <p>Security note: the key and the token are not authenticated unless the transport signs its messages. Any actor able to write into
 * the queue can craft an envelope that references the lock of another message whose token it knows. Treat deduplication keys as a
 * best-effort idempotency primitive, not as a correctness primitive against a hostile queue producer.
 *
 * @param key                    messages with the same key are duplicates
 * @param token                  identifies the owner of the lock; {@code DeduplicateMiddleware} sets it
 * @param ttl                    how long the key is held at most, or null when it never expires
 * @param onlyDeduplicateInQueue whether the key is released when the handling starts, instead of when it ends
 */
public record DeduplicateStamp(String key, String token, Duration ttl, boolean onlyDeduplicateInQueue) implements Stamp {

    public static final Duration DEFAULT_TTL = Duration.ofMinutes(5);

    public static DeduplicateStamp of(String key) {
        return of(key, DEFAULT_TTL, false);
    }

    public static DeduplicateStamp of(String key, Duration ttl, boolean onlyDeduplicateInQueue) {
        return new DeduplicateStamp(key, null, ttl, onlyDeduplicateInQueue);
    }

    public DeduplicateStamp withToken(String token) {
        return new DeduplicateStamp(key, token, ttl, onlyDeduplicateInQueue);
    }
}
