/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.handler;

/** Handles messages in batches instead of one by one. {@link AbstractBatchHandler} implements everything but the processing. */
public interface BatchHandler<M, R> extends MessageHandler<M, R> {

    /**
     * Adds a message to the batch.
     *
     * @param acknowledger tells the outcome of the message once the batch is processed
     *
     * @return the number of pending messages in the batch
     */
    int handle(M message, Acknowledger<R> acknowledger) throws Exception;

    /** Handles a message synchronously: this is used when the message does not come from a worker. */
    @Override
    R handle(M message) throws Exception;

    /**
     * Flushes any pending buffers.
     *
     * @param force whether flushing is required; it can be skipped if not
     */
    void flush(boolean force) throws Exception;
}
