/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.util;

/** @hidden internal helpers */
public final class Throwables {

    private Throwables() {
    }

    /**
     * Rethrows the errors after which the JVM cannot be trusted to go on.
     *
     * <p>Any other throwable of a handler is a failure of its message. A stack overflow is one too: the stack is unwound when it is caught.
     */
    public static void rethrowIfFatal(Throwable e) {
        if (e instanceof VirtualMachineError error && !(e instanceof StackOverflowError)) {
            throw error;
        }
        if (e instanceof InterruptedException) {
            // the failure is reported, but the thread must still know that it was asked to stop
            Thread.currentThread().interrupt();
        }
    }

    /** Throws any exception without declaring it. Never returns: the return type only lets callers write {@code throw}. */
    @SuppressWarnings("unchecked")
    public static <E extends Throwable> RuntimeException sneakyThrow(Throwable e) throws E {
        throw (E) e;
    }

    /** Returns the message of an exception, or its class when it has none. */
    public static String describe(Throwable e) {
        return e.getMessage() == null ? e.getClass().getName() : e.getMessage();
    }
}
