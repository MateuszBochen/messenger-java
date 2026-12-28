/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.listener;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.event.EventDispatcher;
import io.github.mateuszbochen.messenger.event.EventSubscriber;
import io.github.mateuszbochen.messenger.event.ListenerRegistry;
import io.github.mateuszbochen.messenger.event.WorkerMessageFailedEvent;
import io.github.mateuszbochen.messenger.event.WorkerMessageRetriedEvent;
import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import io.github.mateuszbochen.messenger.exception.MessengerException;
import io.github.mateuszbochen.messenger.retry.RetryDecider;
import io.github.mateuszbochen.messenger.retry.RetryStrategy;
import io.github.mateuszbochen.messenger.stamp.DelayStamp;
import io.github.mateuszbochen.messenger.stamp.RedeliveryStamp;
import io.github.mateuszbochen.messenger.stamp.SentForRetryStamp;
import io.github.mateuszbochen.messenger.stamp.Stamp;
import io.github.mateuszbochen.messenger.transport.Sender;
import io.github.mateuszbochen.messenger.util.ServiceLocator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/** Sends the messages that failed back to their transport, as long as the retry strategy of the transport allows it. */
public class SendFailedMessageForRetryListener implements EventSubscriber {

    private static final Logger LOGGER = LoggerFactory.getLogger(SendFailedMessageForRetryListener.class);

    private final ServiceLocator<? extends Sender> senders;
    private final ServiceLocator<? extends RetryStrategy> retryStrategies;
    private final EventDispatcher eventDispatcher;
    private final int historySize;

    /**
     * @param senders         the senders by transport name
     * @param retryStrategies the retry strategies by transport name
     */
    public SendFailedMessageForRetryListener(ServiceLocator<? extends Sender> senders, ServiceLocator<? extends RetryStrategy> retryStrategies, EventDispatcher eventDispatcher) {
        this(senders, retryStrategies, eventDispatcher, 10);
    }

    /** @param historySize how many stamps of each retry are kept: the first one and the last ones */
    public SendFailedMessageForRetryListener(ServiceLocator<? extends Sender> senders, ServiceLocator<? extends RetryStrategy> retryStrategies, EventDispatcher eventDispatcher, int historySize) {
        if (historySize < 2) {
            throw new InvalidArgumentException("The history size must be at least 2.");
        }
        this.senders = senders;
        this.retryStrategies = retryStrategies;
        this.eventDispatcher = eventDispatcher;
        this.historySize = historySize;
    }

    @Override
    public void subscribe(ListenerRegistry registry) {
        registry.addListener(WorkerMessageFailedEvent.class, 100, this::onMessageFailed);
    }

    private void onMessageFailed(WorkerMessageFailedEvent event) {
        String transportName = event.getReceiverName();
        RetryStrategy retryStrategy = retryStrategies.has(transportName) ? retryStrategies.get(transportName) : null;
        Envelope envelope = event.getEnvelope();
        Throwable throwable = event.getThrowable();
        String messageClass = envelope.getMessage().getClass().getName();
        boolean shouldRetry = retryStrategy != null && RetryDecider.shouldRetry(throwable, envelope, retryStrategy);
        int retryCount = RedeliveryStamp.getRetryCountFromEnvelope(envelope);

        if (shouldRetry) {
            if (!senders.has(transportName)) {
                throw new MessengerException("Could not find sender \"%s\" based on the same receiver to send the failed message to for retry.".formatted(transportName));
            }
            event.setForRetry();
            ++retryCount;
            Long requestedDelay = RetryDecider.getDelayFromException(throwable);
            long delay = requestedDelay == null ? retryStrategy.getWaitingTime(envelope, throwable) : requestedDelay;
            LOGGER.warn("Error thrown while handling message {}. Sending for retry #{} using {} ms delay. Error: \"{}\"", messageClass, retryCount, delay, throwable.getMessage(), throwable);

            Envelope retryEnvelope = withLimitedHistory(withLimitedHistory(envelope, new DelayStamp(delay)), new RedeliveryStamp(retryCount));
            retryEnvelope = senders.get(transportName).send(retryEnvelope);
            eventDispatcher.dispatch(new WorkerMessageRetriedEvent(retryEnvelope, transportName));
        } else {
            LOGGER.error("Error thrown while handling message {}. Removing from transport after {} retries. Error: \"{}\"", messageClass, retryCount, throwable.getMessage(), throwable);
        }

        event.addStamps(new SentForRetryStamp(shouldRetry));
    }

    /** Adds a stamp by keeping only the first and the last ones of its class. */
    private Envelope withLimitedHistory(Envelope envelope, Stamp stamp) {
        List<? extends Stamp> history = envelope.all(stamp.getClass());
        if (history.size() < historySize) {
            return envelope.with(stamp);
        }
        List<Stamp> kept = new ArrayList<>();
        kept.add(history.get(0));
        kept.addAll(history.subList(history.size() - historySize + 2, history.size()));
        kept.add(stamp);

        return envelope.withoutAll(stamp.getClass()).with(kept);
    }
}
