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
import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import io.github.mateuszbochen.messenger.exception.ValidationFailedException;
import io.github.mateuszbochen.messenger.stamp.ValidationStamp;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;

import java.util.Set;

/** Validates the messages with Jakarta Validation before they are sent or handled. */
public class ValidationMiddleware implements Middleware {

    private final Validator validator;

    public ValidationMiddleware(Validator validator) {
        this.validator = validator;
    }

    @Override
    public Envelope handle(Envelope envelope, MiddlewareStack stack) {
        ValidationStamp stamp = envelope.last(ValidationStamp.class);
        Class<?>[] groups = stamp == null ? new Class<?>[0] : stamp.groups().stream().map(name -> loadGroup(envelope.getMessage(), name)).toArray(Class<?>[]::new);
        Set<ConstraintViolation<Object>> violations = validator.validate(envelope.getMessage(), groups);
        if (!violations.isEmpty()) {
            throw new ValidationFailedException(envelope, violations);
        }

        return stack.next().handle(envelope, stack);
    }

    private static Class<?> loadGroup(Object message, String name) {
        try {
            // groups come from the queue: loading the class without initializing it runs none of its code
            return Class.forName(name, false, message.getClass().getClassLoader());
        } catch (ClassNotFoundException e) {
            throw new InvalidArgumentException("The validation group \"%s\" does not exist.".formatted(name), e);
        }
    }
}
