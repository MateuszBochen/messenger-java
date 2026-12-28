/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.event;

import io.github.mateuszbochen.messenger.worker.Worker;

import java.time.Duration;
import java.time.Instant;

/**
 * Dispatched when a worker has been started.
 *
 * @param deadline    when the worker must stop, or null when it has no time limit
 * @param idleTimeout how long the worker sleeps between two polls that find no message
 */
public record WorkerStartedEvent(Worker worker, Instant deadline, Duration idleTimeout) {
}
