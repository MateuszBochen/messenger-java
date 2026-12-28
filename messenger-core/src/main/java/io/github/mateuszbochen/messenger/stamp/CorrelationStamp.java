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

/**
 * Ties together the messages of one flow, whatever the buses and transports they travel through.
 *
 * <p>Add it to the message that opens the flow, with the identifier of the request or of the process it belongs to.
 * Every message dispatched while that one is handled inherits it.
 */
public record CorrelationStamp(String id) implements PropagatedStamp {
}
