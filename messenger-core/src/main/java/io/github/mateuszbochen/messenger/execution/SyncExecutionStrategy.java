/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.execution;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.MessageBus;

import java.time.Duration;

/** Handles the messages in the thread of the worker, one after another. */
public final class SyncExecutionStrategy implements ExecutionStrategy {

    private final MessageExecutor executor;

    public SyncExecutionStrategy(MessageBus bus) {
        this.executor = new MessageExecutor(bus);
    }

    @Override
    public void execute(Envelope envelope, ExecutionCallback callback) {
        executor.execute(envelope, callback);
    }

    @Override
    public boolean shouldPauseConsumption() {
        return false;
    }

    @Override
    public boolean await(Duration timeout) {
        return false;
    }

    @Override
    public boolean flush(boolean force) {
        return false;
    }

    @Override
    public void shutdown() {
    }
}
