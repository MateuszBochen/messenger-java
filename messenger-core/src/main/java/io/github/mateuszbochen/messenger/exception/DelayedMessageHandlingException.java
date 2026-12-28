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

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Holds the exceptions of the messages that {@code DispatchAfterCurrentBusMiddleware} handled after the current one. */
public class DelayedMessageHandlingException extends MessengerException implements WrappedExceptions, EnvelopeAwareException {

    private final transient Envelope envelope;
    private final Map<String, Throwable> exceptions = new LinkedHashMap<>();

    public DelayedMessageHandlingException(List<? extends Throwable> exceptions, Envelope envelope) {
        super((exceptions.size() == 1 ? "A delayed message handler threw an exception: \n\n" : "Some delayed message handlers threw an exception: \n\n")
            + exceptions.stream().map(e -> e.getClass().getName() + ": " + e.getMessage()).collect(Collectors.joining(", \n")), exceptions.get(0));
        this.envelope = envelope;
        for (Throwable exception : exceptions) {
            this.exceptions.put(String.valueOf(this.exceptions.size()), exception);
        }
    }

    @Override
    public Envelope getEnvelope() {
        return envelope;
    }

    @Override
    public Map<String, Throwable> getWrappedExceptions() {
        return Collections.unmodifiableMap(exceptions);
    }
}
