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

import io.github.mateuszbochen.messenger.cooldown.CooldownStatus;

/**
 * Dispatched when the worker starts skipping a transport because its cooldown strategy says it is cooling down.
 *
 * <p>It is dispatched once each time the worker starts skipping the transport, not for each fetch it skips, so a cooldown that ends
 * before the worker gets back to the transport is not reported.
 */
public record WorkerTransportCoolingDownEvent(String transportName, CooldownStatus status) {
}
