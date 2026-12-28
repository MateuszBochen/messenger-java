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

import java.util.List;

/**
 * Internal: marks a decoding failure whose signature could not be verified.
 *
 * <p>The envelope it carries can still decode to a signed message, as a claim reference does: the stamps the failure was decoded with
 * must not reach that message.
 *
 * @param stamps the stamps the failure was decoded with
 */
public record UnverifiedDecodingFailureStamp(List<Stamp> stamps) implements NonSendableStamp {
}
