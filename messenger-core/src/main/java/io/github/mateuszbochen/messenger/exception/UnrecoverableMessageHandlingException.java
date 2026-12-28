/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.exception;

/** A concrete implementation of {@link UnrecoverableException} that can be used directly. */
public class UnrecoverableMessageHandlingException extends MessengerException implements UnrecoverableException {

    public UnrecoverableMessageHandlingException(String message) {
        super(message);
    }

    public UnrecoverableMessageHandlingException(String message, Throwable cause) {
        super(message, cause);
    }
}
