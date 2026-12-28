/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.spring;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.exception.HandlerFailedException;
import io.github.mateuszbochen.messenger.middleware.Middleware;
import io.github.mateuszbochen.messenger.middleware.MiddlewareStack;
import io.github.mateuszbochen.messenger.stamp.HandledStamp;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;

/** Handles each message in a transaction, which is rolled back when a handler fails. */
public class TransactionMiddleware implements Middleware {

    private static final Logger LOGGER = LoggerFactory.getLogger(TransactionMiddleware.class);

    private final PlatformTransactionManager transactionManager;

    public TransactionMiddleware(PlatformTransactionManager transactionManager) {
        this.transactionManager = transactionManager;
    }

    @Override
    public Envelope handle(Envelope envelope, MiddlewareStack stack) {
        TransactionStatus status = transactionManager.getTransaction(new DefaultTransactionDefinition());
        Envelope result;
        try {
            result = stack.next().handle(envelope, stack);
        } catch (Throwable e) {
            try {
                transactionManager.rollback(status);
            } catch (RuntimeException rollbackFailure) {
                LOGGER.error("Could not roll back the transaction of a message that failed", rollbackFailure);
                e.addSuppressed(rollbackFailure);
            }
            if (e instanceof HandlerFailedException failure) {
                // the work of the handlers that succeeded is undone too: they must run again when the message is retried
                HandlerFailedException exception = new HandlerFailedException(failure.getEnvelope().withoutAll(HandledStamp.class), failure.getWrappedExceptions());
                exception.addSuppressed(e);
                throw exception;
            }
            throw e;
        }
        transactionManager.commit(status);

        return result;
    }
}
