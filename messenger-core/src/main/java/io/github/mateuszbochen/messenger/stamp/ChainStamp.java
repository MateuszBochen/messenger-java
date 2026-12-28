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

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;

import java.util.List;

/** Lists the messages to dispatch one after another once the current message is handled, see {@code ChainMiddleware}. */
public final class ChainStamp implements Stamp {

    private final List<Object> messages;

    /** @param messages the messages, or messages pre-wrapped in envelopes, in handling order */
    public ChainStamp(Object... messages) {
        this(List.of(messages));
    }

    /** @param messages the messages, or messages pre-wrapped in envelopes, in handling order */
    public ChainStamp(List<?> messages) {
        if (messages.isEmpty()) {
            throw new InvalidArgumentException("A chain needs at least one message.");
        }
        // the chain travels inside another envelope, which does not strip these stamps for it
        this.messages = messages.stream()
            .<Object>map(message -> message instanceof Envelope envelope ? envelope.withoutStampsOfType(NonSendableStamp.class) : message)
            .toList();
    }

    /** Returns the envelope of the first message with a ChainStamp listing the next ones, each one a message or an envelope. */
    public static Envelope envelope(Object first, Object... next) {
        return next.length == 0 ? Envelope.wrap(first) : Envelope.wrap(first, new ChainStamp(next));
    }

    /** Returns messages and envelopes. */
    public List<Object> messages() {
        return messages;
    }
}
