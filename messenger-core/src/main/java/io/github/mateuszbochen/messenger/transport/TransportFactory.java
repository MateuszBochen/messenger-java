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

import io.github.mateuszbochen.messenger.transport.serialization.MessageSerializer;

import java.util.Map;

/** Creates transports from their DSN. */
public interface TransportFactory {

    /** @param options the options of the transport; {@code transport_name} holds its name */
    Transport createTransport(String dsn, Map<String, Object> options, MessageSerializer serializer);

    boolean supports(String dsn, Map<String, Object> options);
}
