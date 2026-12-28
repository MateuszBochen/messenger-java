/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.transport.sync;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.MessageBus;
import io.github.mateuszbochen.messenger.event.EventDispatcher;
import io.github.mateuszbochen.messenger.event.SyncMessageFailedEvent;
import io.github.mateuszbochen.messenger.event.SyncMessageRetryingEvent;
import io.github.mateuszbochen.messenger.exception.DelayedMessageHandlingException;
import io.github.mateuszbochen.messenger.exception.EnvelopeAwareException;
import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import io.github.mateuszbochen.messenger.failure.FailureMessageDispatcher;
import io.github.mateuszbochen.messenger.retry.RetryDecider;
import io.github.mateuszbochen.messenger.retry.RetryStrategy;
import io.github.mateuszbochen.messenger.stamp.DelayStamp;
import io.github.mateuszbochen.messenger.stamp.DispatchOnFailureStamp;
import io.github.mateuszbochen.messenger.stamp.ErrorDetailsStamp;
import io.github.mateuszbochen.messenger.stamp.HandledStamp;
import io.github.mateuszbochen.messenger.stamp.ReceivedStamp;
import io.github.mateuszbochen.messenger.stamp.RedeliveryStamp;
import io.github.mateuszbochen.messenger.stamp.SentStamp;
import io.github.mateuszbochen.messenger.stamp.SentToFailureTransportStamp;
import io.github.mateuszbochen.messenger.stamp.TrustStamp;
import io.github.mateuszbochen.messenger.transport.Sender;
import io.github.mateuszbochen.messenger.transport.Transport;
import io.github.mateuszbochen.messenger.util.Throwables;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Transport that immediately marks messages as received and dispatches them for handling.
 *
 * <p>When a retry strategy is given, a failed message is handled again right away, as many times as the strategy allows. The delays of the
 * strategy are not honored: the transport runs inside the calling thread and does not wait between attempts.
 *
 * <p>When a failure sender is given, a message that still fails is sent to it instead of throwing, and the returned envelope then carries a
 * {@link SentToFailureTransportStamp}. A message with a {@link DispatchOnFailureStamp} is sent to it only when its failure message cannot be
 * dispatched: otherwise, the failure message is dispatched instead and the returned envelope carries the {@link ErrorDetailsStamp} of the
 * failure. The failure messages of the delayed messages that failed in their handlers while the message was handled are dispatched first.
 *
 * <p>A {@link SyncMessageFailedEvent} is dispatched for each failed attempt, and a {@link SyncMessageRetryingEvent} before each new attempt.
 */
public class SyncTransport implements Transport {

    private static final Logger LOGGER = LoggerFactory.getLogger(SyncTransport.class);

    private final MessageBus messageBus;
    private final RetryStrategy retryStrategy;
    private final Sender failureSender;
    private final EventDispatcher eventDispatcher;

    public SyncTransport(MessageBus messageBus) {
        this(messageBus, null, null, EventDispatcher.none());
    }

    /**
     * @param retryStrategy null to never retry
     * @param failureSender null to throw the exception of a message that fails
     */
    public SyncTransport(MessageBus messageBus, RetryStrategy retryStrategy, Sender failureSender, EventDispatcher eventDispatcher) {
        this.messageBus = messageBus;
        this.retryStrategy = retryStrategy;
        this.failureSender = failureSender;
        this.eventDispatcher = eventDispatcher;
    }

    @Override
    public Iterable<Envelope> get(int fetchSize) {
        throw new InvalidArgumentException("You cannot receive messages from the SyncTransport.");
    }

    @Override
    public void ack(Envelope envelope) {
        throw new InvalidArgumentException("You cannot call ack() on the SyncTransport.");
    }

    @Override
    public void reject(Envelope envelope) {
        throw new InvalidArgumentException("You cannot call reject() on the SyncTransport.");
    }

    @Override
    public Envelope send(Envelope envelope) {
        SentStamp sentStamp = envelope.last(SentStamp.class);
        String alias = sentStamp == null ? "sync" : sentStamp.senderAlias() == null ? sentStamp.senderClass() : sentStamp.senderAlias();
        int retryCount = RedeliveryStamp.getRetryCountFromEnvelope(envelope);
        String messageClass = envelope.getMessage().getClass().getName();
        if (!envelope.has(TrustStamp.class) && !envelope.has(ReceivedStamp.class)) {
            // the ReceivedStamp added below must not hide that the envelope was dispatched in this process
            envelope = envelope.with(TrustStamp.trusted());
        }

        while (true) {
            ReceivedStamp receivedStamp = new ReceivedStamp(alias);
            Throwable error;
            try {
                return messageBus.dispatch(envelope.with(receivedStamp));
            } catch (Throwable e) {
                Throwables.rethrowIfFatal(e);
                error = e;
            }

            if (error instanceof EnvelopeAwareException aware && aware.getEnvelope() != null) {
                // keep the stamps added while handling, so that a retry skips the handlers that succeeded,
                // and the ReceivedStamp of a message that came from another transport, which tells it wasn't dispatched in this process
                envelope = new Envelope(aware.getEnvelope().getMessage(), aware.getEnvelope().allStamps().stream().filter(stamp -> stamp != receivedStamp).toList());
            }
            if (error instanceof DelayedMessageHandlingException) {
                // a retry must run the handlers again, so that they dispatch the delayed messages that failed again
                envelope = envelope.withoutAll(HandledStamp.class);
            }

            // a forced retry is bounded by the strategy too: without a wait between
            // attempts, an unbounded retry would loop in place until the failure goes away
            boolean shouldRetry = retryStrategy != null && !Boolean.FALSE.equals(RetryDecider.decideFromException(error)) && retryStrategy.isRetryable(envelope, error);
            eventDispatcher.dispatch(new SyncMessageFailedEvent(envelope, alias, error, shouldRetry));
            if (shouldRetry) {
                envelope = envelope.with(new RedeliveryStamp(++retryCount));
                LOGGER.warn("Error thrown while handling message {}. Retrying #{} immediately. Error: \"{}\"", messageClass, retryCount, error.getMessage(), error);
                eventDispatcher.dispatch(new SyncMessageRetryingEvent(envelope, alias));
                continue;
            }
            if (failureSender == null) {
                throw Throwables.sneakyThrow(error);
            }

            LOGGER.error("Error thrown while handling message {}. Giving up after {} retries. Error: \"{}\"", messageClass, retryCount, error.getMessage(), error);
            ErrorDetailsStamp errorDetails = ErrorDetailsStamp.create(error);
            if (FailureMessageDispatcher.dispatch(messageBus, envelope, error)) {
                return envelope.with(errorDetails);
            }

            return failureSender.send(envelope.with(new SentToFailureTransportStamp(alias), new DelayStamp(0), new RedeliveryStamp(0), errorDetails));
        }
    }
}
