/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.inbox;

/**
 * Records the messages that a consumer handles, so that a redelivered message is not handled twice.
 *
 * <p>The record must be written in the database transaction of the handlers: it is then committed or rolled back with their changes.
 */
public interface Inbox {

    /**
     * Records that a consumer handles a message.
     *
     * @return false when the consumer recorded the message already
     */
    boolean record(String consumer, String messageId);

    /** Removes the record of a message. */
    void forget(String consumer, String messageId);
}
