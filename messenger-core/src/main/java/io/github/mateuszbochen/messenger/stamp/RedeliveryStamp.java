/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.stamp;

import io.github.mateuszbochen.messenger.Envelope;

import java.time.Instant;

/** Applied when a message needs to be redelivered. */
public record RedeliveryStamp(int retryCount, Instant redeliveredAt) implements Stamp {

    public RedeliveryStamp(int retryCount) {
        this(retryCount, Instant.now());
    }

    public static int getRetryCountFromEnvelope(Envelope envelope) {
        RedeliveryStamp stamp = envelope.last(RedeliveryStamp.class);

        return stamp == null ? 0 : stamp.retryCount();
    }
}
