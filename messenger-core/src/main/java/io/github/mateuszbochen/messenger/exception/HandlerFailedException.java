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
import io.github.mateuszbochen.messenger.util.Throwables;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Thrown when one or more handlers failed. */
public class HandlerFailedException extends MessengerException implements WrappedExceptions, EnvelopeAwareException {

    private final transient Envelope envelope;
    private final Map<String, Throwable> exceptions;

    /** @param exceptions the exceptions by name of the handler that threw them */
    public HandlerFailedException(Envelope envelope, Map<String, Throwable> exceptions) {
        super(message(envelope, exceptions), exceptions.values().iterator().next());
        this.envelope = envelope;
        this.exceptions = Collections.unmodifiableMap(new LinkedHashMap<>(exceptions));
    }

    @Override
    public Envelope getEnvelope() {
        return envelope;
    }

    @Override
    public Map<String, Throwable> getWrappedExceptions() {
        return exceptions;
    }

    private static String message(Envelope envelope, Map<String, Throwable> exceptions) {
        String first = Throwables.describe(exceptions.values().iterator().next());

        return "Handling \"%s\" failed: %s".formatted(envelope.getMessage().getClass().getName(),
            exceptions.size() == 1 ? first : "%d handlers failed. First failure is: %s".formatted(exceptions.size(), first));
    }
}
