/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger;

import io.github.mateuszbochen.messenger.listener.StopWorkerOnRestartSignalListener;
import io.github.mateuszbochen.messenger.util.KeyValueStore;

import java.time.Instant;

/** Stops the running workers after their current message, so that a process manager can restart them. */
public final class WorkerRestarter {

    private final KeyValueStore store;

    /** @param store must be shared with the processes of the workers */
    public WorkerRestarter(KeyValueStore store) {
        this.store = store;
    }

    /** @param transportNames the transports whose workers to stop, or none to stop all workers */
    public void restart(String... transportNames) {
        String now = Instant.now().toString();
        if (transportNames.length == 0) {
            store.put(StopWorkerOnRestartSignalListener.key(null), now);
        }
        for (String transportName : transportNames) {
            store.put(StopWorkerOnRestartSignalListener.key(transportName), now);
        }
    }
}
