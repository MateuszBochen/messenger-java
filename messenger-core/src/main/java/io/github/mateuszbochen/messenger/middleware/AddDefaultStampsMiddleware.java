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
import io.github.mateuszbochen.messenger.message.DefaultStampsProvider;
import io.github.mateuszbochen.messenger.stamp.Stamp;

/** Adds the stamps of the messages that implement {@link DefaultStampsProvider}. */
public class AddDefaultStampsMiddleware implements Middleware {

    @Override
    public Envelope handle(Envelope envelope, MiddlewareStack stack) {
        return stack.next().handle(addDefaultStamps(envelope), stack);
    }

    static Envelope addDefaultStamps(Envelope envelope) {
        if (envelope.getMessage() instanceof DefaultStampsProvider provider) {
            for (Stamp stamp : provider.getDefaultStamps()) {
                if (!envelope.has(stamp.getClass())) {
                    envelope = envelope.with(stamp);
                }
            }
        }

        return envelope;
    }
}
