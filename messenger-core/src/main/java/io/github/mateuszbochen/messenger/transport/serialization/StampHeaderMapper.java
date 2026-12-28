/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.transport.serialization;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.stamp.Stamp;

import java.util.List;
import java.util.Map;

/**
 * Maps stamps to plain headers and back, so that {@link InteropSerializer} can send stamps to another application.
 *
 * <p>A mapper must not throw when it cannot read a header value: it must return no stamp for that value instead. {@code NonSendableStamp}s are
 * neither given to {@link #toHeaders} nor accepted from {@link #toStamps}.
 */
public interface StampHeaderMapper {

    /** Returns the headers to send for the stamps of the envelope. */
    Map<String, String> toHeaders(Envelope envelope);

    /** Returns the stamps to add to a received envelope. */
    List<Stamp> toStamps(Map<String, String> headers);
}
