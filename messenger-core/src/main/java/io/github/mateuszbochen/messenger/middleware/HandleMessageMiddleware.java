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
import io.github.mateuszbochen.messenger.event.EventDispatcher;
import io.github.mateuszbochen.messenger.event.HandlerFailureEvent;
import io.github.mateuszbochen.messenger.event.HandlerStartingEvent;
import io.github.mateuszbochen.messenger.event.HandlerSuccessEvent;
import io.github.mateuszbochen.messenger.exception.HandlerFailedException;
import io.github.mateuszbochen.messenger.exception.InvalidMessageSignatureException;
import io.github.mateuszbochen.messenger.exception.LogicException;
import io.github.mateuszbochen.messenger.exception.NoHandlerForMessageException;
import io.github.mateuszbochen.messenger.handler.Acknowledger;
import io.github.mateuszbochen.messenger.handler.HandlerDescriptor;
import io.github.mateuszbochen.messenger.handler.HandlersLocator;
import io.github.mateuszbochen.messenger.stamp.AckStamp;
import io.github.mateuszbochen.messenger.stamp.FlushBatchHandlersStamp;
import io.github.mateuszbochen.messenger.stamp.HandledStamp;
import io.github.mateuszbochen.messenger.stamp.HandlerArgumentsStamp;
import io.github.mateuszbochen.messenger.stamp.NoAutoAckStamp;
import io.github.mateuszbochen.messenger.stamp.TrustStamp;
import io.github.mateuszbochen.messenger.util.Throwables;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/** Calls the handlers of a message. It must be the last middleware, or close to it. */
public class HandleMessageMiddleware implements Middleware {

    private static final Logger LOGGER = LoggerFactory.getLogger(HandleMessageMiddleware.class);

    private final HandlersLocator handlersLocator;
    private final boolean allowNoHandlers;
    private final EventDispatcher eventDispatcher;

    public HandleMessageMiddleware(HandlersLocator handlersLocator) {
        this(handlersLocator, false, EventDispatcher.none());
    }

    /** @param allowNoHandlers when false, a message without handler throws a {@link NoHandlerForMessageException} */
    public HandleMessageMiddleware(HandlersLocator handlersLocator, boolean allowNoHandlers, EventDispatcher eventDispatcher) {
        this.handlersLocator = handlersLocator;
        this.allowNoHandlers = allowNoHandlers;
        this.eventDispatcher = eventDispatcher;
    }

    @Override
    public Envelope handle(Envelope envelope, MiddlewareStack stack) {
        String messageClass = envelope.getMessage().getClass().getName();
        FlushBatchHandlersStamp flushStamp = envelope.last(FlushBatchHandlersStamp.class);
        Map<String, Throwable> exceptions = new LinkedHashMap<>();
        // the stamps of the handlers that succeeded, which a batch can read from another thread
        List<HandledStamp> handledStamps = new CopyOnWriteArrayList<>();
        boolean handled = false;

        for (HandlerDescriptor descriptor : handlersLocator.getHandlers(envelope)) {
            handled = true;
            // a flush dispatch never runs handlers, since the envelope of a failed message can miss the stamps of the handlers that succeeded
            if (flushStamp != null || hasAlreadyBeenHandled(envelope, descriptor)) {
                continue;
            }
            eventDispatcher.dispatch(new HandlerStartingEvent(envelope, descriptor));
            Throwable failure = null;
            Acknowledger<Object> acknowledger = null;
            boolean ackPending = false;
            try {
                if (descriptor.getOptions().sign() && !TrustStamp.isEnvelopeTrusted(envelope)) {
                    throw new InvalidMessageSignatureException("Handler \"%s\" requires a verified signature, but message \"%s\" comes from data that was not verified: set the \"sign\" option of its transport.".formatted(descriptor.getName(), messageClass));
                }
                Object result;
                AckStamp ackStamp = envelope.last(AckStamp.class);
                if (descriptor.getBatchHandler() != null && ackStamp != null) {
                    acknowledger = createAcknowledger(envelope, ackStamp, descriptor, handledStamps);
                    result = invoke(descriptor, envelope, acknowledger);
                    if ((Integer) result < 0) {
                        throw new LogicException("A batch handler must return the size of the current batch as a positive integer, \"%s\" returned from \"%s\".".formatted(result, descriptor.getName()));
                    }
                    if (!acknowledger.isAcknowledged()) {
                        ackPending = true;
                        envelope = envelope.with(new NoAutoAckStamp(descriptor));
                    } else if (acknowledger.getError() != null) {
                        throw acknowledger.getError();
                    } else {
                        result = acknowledger.getResult();
                    }
                } else {
                    result = invoke(descriptor, envelope, null);
                }

                HandledStamp handledStamp = HandledStamp.fromDescriptor(descriptor, result);
                envelope = envelope.with(handledStamp);
                if (!ackPending) {
                    handledStamps.add(handledStamp);
                }
                LOGGER.debug("Message {} handled by {}", messageClass, descriptor.getName());
            } catch (Throwable e) {
                Throwables.rethrowIfFatal(e);
                failure = e;
                exceptions.put(descriptor.getName(), e);
            }

            // a batch handler resolves its outcome through the acknowledger, which dispatches the event then
            if (acknowledger == null || !acknowledger.isAcknowledged()) {
                if (failure != null) {
                    eventDispatcher.dispatch(new HandlerFailureEvent(envelope, descriptor, failure));
                } else if (!ackPending) {
                    eventDispatcher.dispatch(new HandlerSuccessEvent(envelope, descriptor));
                }
            }
        }

        if (flushStamp != null) {
            for (NoAutoAckStamp stamp : envelope.all(NoAutoAckStamp.class)) {
                handled = true;
                try {
                    stamp.handlerDescriptor().getBatchHandler().flush(flushStamp.force());
                } catch (Throwable e) {
                    Throwables.rethrowIfFatal(e);
                    exceptions.put(stamp.handlerDescriptor().getName(), e);
                }
            }
        }

        if (!handled) {
            if (!allowNoHandlers) {
                throw new NoHandlerForMessageException("No handler for message \"%s\".".formatted(messageClass));
            }
            LOGGER.info("No handler for message {}", messageClass);
        }
        if (!exceptions.isEmpty()) {
            throw new HandlerFailedException(envelope, exceptions);
        }

        return stack.next().handle(envelope, stack);
    }

    private Acknowledger<Object> createAcknowledger(Envelope envelope, AckStamp ackStamp, HandlerDescriptor descriptor, List<HandledStamp> handledStamps) {
        int handledBefore = handledStamps.size();

        return new Acknowledger<>(descriptor.getName(), (error, result) -> {
            if (error == null) {
                Envelope handledEnvelope = envelope.with(HandledStamp.fromDescriptor(descriptor, result));
                eventDispatcher.dispatch(new HandlerSuccessEvent(handledEnvelope, descriptor));
                ackStamp.ack(handledEnvelope, null);

                return;
            }
            eventDispatcher.dispatch(new HandlerFailureEvent(envelope, descriptor, error));
            // a retry must skip the handlers that succeeded after this batch handler
            // a nack sent during the dispatch must not wait for them, since outer middleware may undo their work
            Envelope failedEnvelope = envelope.with(handledStamps.stream().skip(handledBefore).toList());
            ackStamp.ack(failedEnvelope, new HandlerFailedException(failedEnvelope, Map.of(descriptor.getName(), error)));
        }, () -> ackStamp.deferFlush(descriptor));
    }

    private static Object invoke(HandlerDescriptor descriptor, Envelope envelope, Acknowledger<Object> acknowledger) throws Throwable {
        HandlerArgumentsStamp argumentsStamp = envelope.last(HandlerArgumentsStamp.class);

        return descriptor.invoke(envelope, acknowledger, argumentsStamp == null ? List.of() : argumentsStamp.additionalArguments());
    }

    private static boolean hasAlreadyBeenHandled(Envelope envelope, HandlerDescriptor descriptor) {
        return envelope.all(HandledStamp.class).stream().anyMatch(stamp -> stamp.handlerName().equals(descriptor.getName()));
    }
}
