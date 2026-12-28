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

/** Overrides the transports of the routing configuration for one message. */
public record TransportNamesStamp(List<String> transportNames) implements Stamp {

    public static TransportNamesStamp of(String... transportNames) {
        return new TransportNamesStamp(List.of(transportNames));
    }
}
