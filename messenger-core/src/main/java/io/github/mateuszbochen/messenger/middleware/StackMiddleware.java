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

import java.util.List;

/** Unstacks a list of middleware, then returns the envelope as it is. Create one instance per dispatched message. */
public class StackMiddleware implements Middleware, MiddlewareStack {

    private final List<? extends Middleware> middleware;
    private int offset;

    public StackMiddleware(Middleware... middleware) {
        this(List.of(middleware));
    }

    public StackMiddleware(List<? extends Middleware> middleware) {
        this.middleware = middleware;
    }

    @Override
    public Middleware next() {
        return offset < middleware.size() ? middleware.get(offset++) : this;
    }

    @Override
    public Envelope handle(Envelope envelope, MiddlewareStack stack) {
        return envelope;
    }
}
