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

/** Tells which messages of a batch were sent when some of them could not be. */
public class BatchSendFailedException extends MessengerException {

    private final transient Map<Integer, Envelope> envelopes;
    private final Map<Integer, Throwable> exceptions;

    /**
     * @param envelopes  the envelopes that did not fail, by their key in the batch
     * @param exceptions the exceptions that prevented sending the other envelopes, by their key in the batch
     */
    public BatchSendFailedException(Map<Integer, Envelope> envelopes, Map<Integer, ? extends Throwable> exceptions) {
        super("Sending %d message%s of the batch failed: %s".formatted(exceptions.size(), exceptions.size() == 1 ? "" : "s",
            Throwables.describe(exceptions.values().iterator().next())), exceptions.values().iterator().next());
        this.envelopes = Collections.unmodifiableMap(new LinkedHashMap<>(envelopes));
        this.exceptions = Collections.unmodifiableMap(new LinkedHashMap<>(exceptions));
    }

    public Map<Integer, Envelope> getEnvelopes() {
        return envelopes;
    }

    public Map<Integer, Throwable> getExceptions() {
        return exceptions;
    }
}
