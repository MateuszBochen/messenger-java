/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.middleware;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.stamp.BusNameStamp;

/** Adds the {@link BusNameStamp} to the envelope. */
public class AddBusNameStampMiddleware implements Middleware {

    private final BusNameStamp stamp;

    public AddBusNameStampMiddleware(String busName) {
        this.stamp = new BusNameStamp(busName);
    }

    @Override
    public Envelope handle(Envelope envelope, MiddlewareStack stack) {
        return stack.next().handle(envelope.has(BusNameStamp.class) ? envelope : envelope.with(stamp), stack);
    }
}
