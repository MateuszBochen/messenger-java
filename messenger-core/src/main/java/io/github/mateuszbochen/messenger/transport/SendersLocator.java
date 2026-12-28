/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.transport;

import io.github.mateuszbochen.messenger.Envelope;

import java.util.Map;

/** Maps a message to its senders. */
@FunctionalInterface
public interface SendersLocator {

    /** Returns the senders by name, in sending order. */
    Map<String, Sender> getSenders(Envelope envelope);
}
