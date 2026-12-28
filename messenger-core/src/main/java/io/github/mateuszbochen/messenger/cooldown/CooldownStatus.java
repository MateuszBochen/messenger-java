/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.cooldown;

import java.time.Instant;

/**
 * Tells whether a transport is cooling down, and until when if that is known.
 *
 * @param end when the cooldown ends, or null when the transport is not cooling down or the end is not known
 */
public record CooldownStatus(boolean isCoolingDown, Instant end) {

    public static CooldownStatus inactive() {
        return new CooldownStatus(false, null);
    }

    public static CooldownStatus until(Instant end) {
        return new CooldownStatus(true, end);
    }

    /** The transport is cooling down, until a time that is not known. */
    public static CooldownStatus indefinite() {
        return new CooldownStatus(true, null);
    }
}
