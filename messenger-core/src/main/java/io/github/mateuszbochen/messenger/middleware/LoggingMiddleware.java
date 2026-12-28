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
import io.github.mateuszbochen.messenger.stamp.SentStamp;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.TimeUnit;

/**
 * Measures processing time, then logs whether the message was handled, sent to a transport, or failed.
 *
 * <p>Optional middleware: add it at whatever position in the stack suits your logging needs.
 */
public class LoggingMiddleware implements Middleware {

    private final Logger logger;

    public LoggingMiddleware() {
        this(LoggerFactory.getLogger(LoggingMiddleware.class));
    }

    public LoggingMiddleware(Logger logger) {
        this.logger = logger;
    }

    @Override
    public Envelope handle(Envelope envelope, MiddlewareStack stack) {
        String messageClass = envelope.getMessage().getClass().getName();
        long start = System.nanoTime();
        try {
            envelope = stack.next().handle(envelope, stack);
        } catch (Throwable e) {
            logger.error("Unable to handle \"{}\" message ({} ms).", messageClass, elapsedMillis(start), e);
            throw e;
        }
        logger.info(envelope.has(SentStamp.class) ? "\"{}\" message sent to transport ({} ms)." : "\"{}\" message successfully handled ({} ms).", messageClass, elapsedMillis(start));

        return envelope;
    }

    private static long elapsedMillis(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }
}
