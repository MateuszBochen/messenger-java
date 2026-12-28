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

import io.github.mateuszbochen.messenger.exception.HandlerFailedException;
import io.github.mateuszbochen.messenger.exception.RecoverableException;

import java.util.Objects;

/** Applied when a message fails due to an exception in the handler. */
public record ErrorDetailsStamp(String exceptionClass, String exceptionMessage, FlattenedException flattenedException) implements Stamp {

    /**
     * Describes an exception without holding it, so that it can be sent to a transport.
     *
     * @param file     where the exception was created, or null when it is unknown
     * @param previous the cause of the exception, or null
     */
    public record FlattenedException(String className, String message, String file, int line, FlattenedException previous) {

        // an exception that is its own indirect cause must not be followed forever
        private static final int MAX_DEPTH = 20;

        public static FlattenedException of(Throwable throwable) {
            return of(throwable, 0);
        }

        private static FlattenedException of(Throwable throwable, int depth) {
            if (throwable == null || depth == MAX_DEPTH) {
                return null;
            }
            StackTraceElement[] trace = throwable.getStackTrace();
            StackTraceElement origin = trace.length == 0 ? null : trace[0];

            return new FlattenedException(throwable.getClass().getName(), throwable.getMessage(),
                origin == null ? null : origin.getClassName(), origin == null ? 0 : origin.getLineNumber(), of(throwable.getCause(), depth + 1));
        }
    }

    public static ErrorDetailsStamp create(Throwable throwable) {
        if (throwable instanceof HandlerFailedException && throwable.getCause() != null) {
            throwable = throwable.getCause();
        }

        return new ErrorDetailsStamp(throwable.getClass().getName(), Objects.requireNonNullElse(throwable.getMessage(), ""),
            throwable instanceof RecoverableException ? null : FlattenedException.of(throwable));
    }

    /** Tells whether both stamps describe the same error: the messages are not compared when the origin of both errors is known. */
    public boolean describesSameErrorAs(ErrorDetailsStamp that) {
        if (that == null) {
            return false;
        }
        if (flattenedException != null && that.flattenedException != null) {
            return flattenedException.className().equals(that.flattenedException.className())
                && Objects.equals(flattenedException.file(), that.flattenedException.file())
                && flattenedException.line() == that.flattenedException.line();
        }

        return exceptionClass.equals(that.exceptionClass) && Objects.equals(exceptionMessage, that.exceptionMessage);
    }
}
