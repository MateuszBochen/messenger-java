/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.transport;

import io.github.mateuszbochen.messenger.Envelope;

/** Used when a receiver has the ability to list messages and find specific messages. It should add the {@code TransportMessageIdStamp} to them. */
public interface ListableReceiver extends Receiver {

    /** Returns the messages of this receiver, up to the limit when it is not null. They get the same stamps as with {@code get()}. */
    Iterable<Envelope> all(Integer limit);

    /** Returns the message with the given id, or null. The id can come from a command line, as a string. */
    Envelope find(Object id);
}
