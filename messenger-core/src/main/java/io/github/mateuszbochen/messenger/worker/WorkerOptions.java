/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.worker;

import java.time.Duration;
import java.util.List;

/**
 * The options of a run of a worker. Start from {@link #DEFAULTS}.
 *
 * @param sleep         the time to sleep after no messages are found
 * @param timeLimit     how long the worker handles new messages, null means no limit
 * @param stopWhenEmpty whether to stop once the receivers have no message left (a receiver cooling down or failing to fetch counts as having none),
 *                      after handling the messages in flight and the pending batches
 * @param queues        the queues to consume from, empty means all queues; otherwise, all receivers must implement {@code QueueReceiver}
 * @param fetchSize     the number of messages to fetch per call to a receiver
 * @param busName       the bus to dispatch the messages to, or null to use the one they were first dispatched to
 * @param keepalive     how often to tell the transports that support it that the messages are still being processed, null means never
 */
public record WorkerOptions(Duration sleep, Duration timeLimit, boolean stopWhenEmpty, List<String> queues, int fetchSize, String busName, Duration keepalive) {

    public static final WorkerOptions DEFAULTS = new WorkerOptions(Duration.ofSeconds(1), null, false, List.of(), 1, null, null);

    public WorkerOptions withSleep(Duration sleep) {
        return new WorkerOptions(sleep, timeLimit, stopWhenEmpty, queues, fetchSize, busName, keepalive);
    }

    public WorkerOptions withTimeLimit(Duration timeLimit) {
        return new WorkerOptions(sleep, timeLimit, stopWhenEmpty, queues, fetchSize, busName, keepalive);
    }

    public WorkerOptions withStopWhenEmpty(boolean stopWhenEmpty) {
        return new WorkerOptions(sleep, timeLimit, stopWhenEmpty, queues, fetchSize, busName, keepalive);
    }

    public WorkerOptions withQueues(List<String> queues) {
        return new WorkerOptions(sleep, timeLimit, stopWhenEmpty, List.copyOf(queues), fetchSize, busName, keepalive);
    }

    public WorkerOptions withFetchSize(int fetchSize) {
        return new WorkerOptions(sleep, timeLimit, stopWhenEmpty, queues, fetchSize, busName, keepalive);
    }

    public WorkerOptions withBusName(String busName) {
        return new WorkerOptions(sleep, timeLimit, stopWhenEmpty, queues, fetchSize, busName, keepalive);
    }

    public WorkerOptions withKeepalive(Duration keepalive) {
        return new WorkerOptions(sleep, timeLimit, stopWhenEmpty, queues, fetchSize, busName, keepalive);
    }
}
