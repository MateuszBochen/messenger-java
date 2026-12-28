/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.event;

import io.github.mateuszbochen.messenger.Envelope;

/** Dispatched after a message was received from a transport and successfully handled. */
public final class WorkerMessageHandledEvent extends WorkerMessageEvent {

    public WorkerMessageHandledEvent(Envelope envelope, String receiverName) {
        super(envelope, receiverName);
    }
}
