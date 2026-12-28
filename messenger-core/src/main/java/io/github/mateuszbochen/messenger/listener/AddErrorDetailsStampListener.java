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

import io.github.mateuszbochen.messenger.event.EventSubscriber;
import io.github.mateuszbochen.messenger.event.ListenerRegistry;
import io.github.mateuszbochen.messenger.event.WorkerMessageFailedEvent;
import io.github.mateuszbochen.messenger.stamp.ErrorDetailsStamp;

/** Describes the failure of a message in a stamp, for the retries and the failure transport. */
public final class AddErrorDetailsStampListener implements EventSubscriber {

    @Override
    public void subscribe(ListenerRegistry registry) {
        registry.addListener(WorkerMessageFailedEvent.class, 200, this::onMessageFailed);
    }

    private void onMessageFailed(WorkerMessageFailedEvent event) {
        ErrorDetailsStamp stamp = ErrorDetailsStamp.create(event.getThrowable());
        // do not append duplicate information
        if (!stamp.describesSameErrorAs(event.getEnvelope().last(ErrorDetailsStamp.class))) {
            event.addStamps(stamp);
        }
    }
}
