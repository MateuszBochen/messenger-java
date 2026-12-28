/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.failure;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.MessageBus;
import io.github.mateuszbochen.messenger.exception.DelayedMessageHandlingException;
import io.github.mateuszbochen.messenger.exception.HandlerFailedException;
import io.github.mateuszbochen.messenger.middleware.FlowContextMiddleware;
import io.github.mateuszbochen.messenger.stamp.BusNameStamp;
import io.github.mateuszbochen.messenger.stamp.CausationStamp;
import io.github.mateuszbochen.messenger.stamp.DispatchOnFailureStamp;
import io.github.mateuszbochen.messenger.stamp.ErrorDetailsStamp;
import io.github.mateuszbochen.messenger.stamp.FailedMessageStamp;
import io.github.mateuszbochen.messenger.stamp.MessageIdStamp;
import io.github.mateuszbochen.messenger.stamp.NonSendableStamp;
import io.github.mateuszbochen.messenger.stamp.TrustStamp;
import io.github.mateuszbochen.messenger.util.Throwables;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.IdentityHashMap;
import java.util.Map;

/** Internal: dispatches the messages named by the {@link DispatchOnFailureStamp}s of failed envelopes. */
public final class FailureMessageDispatcher {

    private static final Logger LOGGER = LoggerFactory.getLogger(FailureMessageDispatcher.class);

    private FailureMessageDispatcher() {
    }

    /**
     * Dispatches the failure message of a failed envelope, after the failure messages of the delayed messages whose handlers failed while it was handled.
     *
     * <p>A stamp shared by several messages, as the steps of a chain share it, dispatches its failure message once, for the delayed message that failed.
     *
     * <p>Each failure message gets a {@link FailedMessageStamp} holding the message that failed, an {@link ErrorDetailsStamp} describing its failure,
     * and the bus name of that message unless it names its own bus. It is dispatched without non-sendable stamps, and as untrusted when the message
     * that failed is not trusted, since whoever created that message chose its failure message too. It continues the flow of the message that failed.
     *
     * <p>A failure to dispatch a failure message is logged and swallowed: it must not replace the original failure, and the caller then handles the
     * failed envelope as if it had no failure message.
     *
     * @return whether the failure message of the failed envelope was dispatched, possibly for a delayed message that shares its stamp
     */
    public static boolean dispatch(MessageBus bus, Envelope failedEnvelope, Throwable throwable) {
        Map<Object, Boolean> dispatched = new IdentityHashMap<>();
        if (throwable instanceof DelayedMessageHandlingException delayed) {
            for (HandlerFailedException exception : delayed.getWrappedExceptions(HandlerFailedException.class, false)) {
                DispatchOnFailureStamp stamp = exception.getEnvelope().last(DispatchOnFailureStamp.class);
                if (stamp != null && !dispatched.containsKey(stamp.message())) {
                    dispatched.put(stamp.message(), dispatchFailureMessage(bus, exception.getEnvelope(), stamp, exception));
                }
            }
        }
        DispatchOnFailureStamp stamp = failedEnvelope.last(DispatchOnFailureStamp.class);
        if (stamp == null) {
            return false;
        }
        Boolean alreadyDispatched = dispatched.get(stamp.message());

        return alreadyDispatched == null ? dispatchFailureMessage(bus, failedEnvelope, stamp, throwable) : alreadyDispatched;
    }

    private static boolean dispatchFailureMessage(MessageBus bus, Envelope failedEnvelope, DispatchOnFailureStamp stamp, Throwable throwable) {
        Envelope envelope = Envelope.wrap(stamp.message()).withoutStampsOfType(NonSendableStamp.class)
            .with(new FailedMessageStamp(failedEnvelope.getMessage()), ErrorDetailsStamp.create(throwable));
        envelope = FlowContextMiddleware.propagate(envelope, failedEnvelope);
        MessageIdStamp messageId = failedEnvelope.last(MessageIdStamp.class);
        if (messageId != null && !envelope.has(CausationStamp.class)) {
            envelope = envelope.with(new CausationStamp(messageId.id()));
        }
        BusNameStamp busName = failedEnvelope.last(BusNameStamp.class);
        if (busName != null && !envelope.has(BusNameStamp.class)) {
            envelope = envelope.with(busName);
        }
        if (!TrustStamp.isEnvelopeTrusted(failedEnvelope)) {
            envelope = envelope.with(TrustStamp.untrusted());
        }

        String failureClass = envelope.getMessage().getClass().getName();
        String messageClass = failedEnvelope.getMessage().getClass().getName();
        LOGGER.info("Dispatching {} because message {} failed.", failureClass, messageClass);
        try {
            bus.dispatch(envelope);

            return true;
        } catch (Throwable e) {
            Throwables.rethrowIfFatal(e);
            LOGGER.error("Failed dispatching {} after message {} failed.", failureClass, messageClass, e);

            return false;
        }
    }
}
