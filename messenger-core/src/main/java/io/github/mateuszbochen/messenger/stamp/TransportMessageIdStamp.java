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
 * Added by a sender or receiver to indicate the id of this message in that transport.
 *
 * @param id some identifier of the message in a transport; prefer a String or a Number, so that it survives encoding
 */
public record TransportMessageIdStamp(Object id) implements Stamp {
}
