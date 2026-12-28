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

/** Gives additional arguments to the handler methods, after the message. */
public record HandlerArgumentsStamp(List<Object> additionalArguments) implements NonSendableStamp {

    public static HandlerArgumentsStamp of(Object... additionalArguments) {
        return new HandlerArgumentsStamp(List.of(additionalArguments));
    }
}
