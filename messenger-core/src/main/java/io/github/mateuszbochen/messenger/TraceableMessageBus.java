/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger;

import io.github.mateuszbochen.messenger.stamp.Stamp;
import io.github.mateuszbochen.messenger.transport.BatchCollector;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/** Records the messages dispatched on a bus, for tests and debugging tools. */
public class TraceableMessageBus implements MessageBus {

    /**
     * @param stamps              the stamps given to the bus
     * @param caller              the code that dispatched the message, or null when it is unknown
     * @param exception           what the bus threw, or null
     * @param stampsAfterDispatch the stamps of the envelope the bus returned
     */
    public record DispatchedMessage(Object message, List<Stamp> stamps, StackTraceElement caller, Instant callTime, Throwable exception, List<Stamp> stampsAfterDispatch) {
    }

    private static final Set<String> HELPERS = Set.of(HandlingBus.class.getName(), BatchDispatcher.class.getName(), BatchCollector.class.getName());

    private final MessageBus decoratedBus;
    private final List<DispatchedMessage> dispatchedMessages = new CopyOnWriteArrayList<>();

    public TraceableMessageBus(MessageBus decoratedBus) {
        this.decoratedBus = decoratedBus;
    }

    @Override
    public Envelope dispatch(Object message, Collection<? extends Stamp> stamps) {
        Envelope envelope = Envelope.wrap(message, stamps);
        List<Stamp> before = envelope.allStamps();
        StackTraceElement caller = findCaller();
        Instant callTime = Instant.now();
        Throwable exception = null;
        try {
            return envelope = decoratedBus.dispatch(message, stamps);
        } catch (Throwable e) {
            exception = e;
            throw e;
        } finally {
            dispatchedMessages.add(new DispatchedMessage(envelope.getMessage(), before, caller, callTime, exception, envelope.allStamps()));
        }
    }

    public List<DispatchedMessage> getDispatchedMessages() {
        return List.copyOf(dispatchedMessages);
    }

    public void reset() {
        dispatchedMessages.clear();
    }

    private static StackTraceElement findCaller() {
        return StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE).walk(frames -> frames
            .filter(frame -> !MessageBus.class.isAssignableFrom(frame.getDeclaringClass()) && !HELPERS.contains(frame.getClassName()))
            .findFirst().map(StackWalker.StackFrame::toStackTraceElement).orElse(null));
    }
}
