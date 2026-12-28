/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.ratelimiter;

/** Limits how fast a worker consumes a transport. */
public interface RateLimiter {

    /** Takes a token, and returns false when none is available. */
    boolean tryAcquire();

    /** Waits until a token is available, and takes it. */
    void acquire() throws InterruptedException;
}
