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

/** Dispatched after the worker processed a message or didn't receive a message at all. */
public final class WorkerRunningEvent {

    private final Worker worker;
    private final boolean idle;
    private boolean skipSleep;

    public WorkerRunningEvent(Worker worker, boolean idle) {
        this.worker = worker;
        this.idle = idle;
    }

    public Worker getWorker() {
        return worker;
    }

    /** Returns true when no message has been received by the worker. */
    public boolean isWorkerIdle() {
        return idle;
    }

    /**
     * Tells an idle worker to poll its receivers again right away instead of sleeping.
     *
     * <p>Meant for listeners that block until a message is available, e.g. on a database notification.
     */
    public void skipSleep() {
        skipSleep = true;
    }

    public boolean shouldSkipSleep() {
        return skipSleep;
    }
}
