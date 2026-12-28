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

/** Tells a {@link Stopwatch} when each of the next middleware starts and stops. Add it first. */
public class TraceableMiddleware implements Middleware {

    private final Stopwatch stopwatch;
    private final String busName;

    public TraceableMiddleware(Stopwatch stopwatch, String busName) {
        this.stopwatch = stopwatch;
        this.busName = busName;
    }

    @Override
    public Envelope handle(Envelope envelope, MiddlewareStack stack) {
        TraceableStack traceableStack = new TraceableStack(stack);
        try {
            return traceableStack.next().handle(envelope, traceableStack);
        } finally {
            traceableStack.stop();
        }
    }

    private final class TraceableStack implements MiddlewareStack {

        private final MiddlewareStack stack;
        private String currentEvent;

        private TraceableStack(MiddlewareStack stack) {
            this.stack = stack;
        }

        @Override
        public Middleware next() {
            stop();
            Middleware next = stack.next();
            currentEvent = "%s on \"%s\"".formatted(stack == next ? "Tail" : '"' + next.getClass().getName() + '"', busName);
            stopwatch.start(currentEvent, "messenger.middleware");

            return next;
        }

        private void stop() {
            if (currentEvent != null) {
                stopwatch.stop(currentEvent);
            }
            currentEvent = null;
        }
    }
}
