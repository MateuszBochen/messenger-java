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

import io.github.mateuszbochen.messenger.Envelope;
import jakarta.validation.ConstraintViolation;

import java.util.Set;

public class ValidationFailedException extends MessengerException implements EnvelopeAwareException {

    private final transient Envelope envelope;
    private final transient Set<ConstraintViolation<Object>> violations;

    public ValidationFailedException(Envelope envelope, Set<ConstraintViolation<Object>> violations) {
        super("Message of type \"%s\" failed validation.".formatted(envelope.getMessage().getClass().getName()));
        this.envelope = envelope;
        this.violations = Set.copyOf(violations);
    }

    public Object getViolatingMessage() {
        return envelope.getMessage();
    }

    public Set<ConstraintViolation<Object>> getViolations() {
        return violations;
    }

    @Override
    public Envelope getEnvelope() {
        return envelope;
    }
}
