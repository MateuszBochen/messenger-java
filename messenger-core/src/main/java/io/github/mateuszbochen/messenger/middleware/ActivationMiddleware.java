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

import java.util.function.Predicate;

/** Executes the inner middleware according to an activation strategy. */
public class ActivationMiddleware implements Middleware {

    private final Middleware inner;
    private final Predicate<Envelope> activated;

    public ActivationMiddleware(Middleware inner, boolean activated) {
        this(inner, envelope -> activated);
    }

    public ActivationMiddleware(Middleware inner, Predicate<Envelope> activated) {
        this.inner = inner;
        this.activated = activated;
    }

    @Override
    public Envelope handle(Envelope envelope, MiddlewareStack stack) {
        return (activated.test(envelope) ? inner : stack.next()).handle(envelope, stack);
    }
}
