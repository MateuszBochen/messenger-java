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

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;

/**
 * Apply this stamp to delay delivery of your message on a transport.
 *
 * @param delay the delay in milliseconds
 */
public record DelayStamp(long delay) implements Stamp {

    public static DelayStamp delayFor(Duration duration) {
        return new DelayStamp(duration.toMillis());
    }

    public static DelayStamp delayUntil(Instant instant) {
        return delayUntil(instant, InstantSource.system());
    }

    public static DelayStamp delayUntil(Instant instant, InstantSource clock) {
        return delayFor(Duration.between(clock.instant(), instant));
    }
}
