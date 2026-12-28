/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.spring;

import io.github.mateuszbochen.messenger.transport.serialization.MessageTypes;

/** A bean of this type can allow more message types to be decoded, or give them other names. */
@FunctionalInterface
public interface MessageTypesCustomizer {

    void customize(MessageTypes.Builder builder);
}
