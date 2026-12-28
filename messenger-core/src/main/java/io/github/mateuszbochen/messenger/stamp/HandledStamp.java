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

import io.github.mateuszbochen.messenger.handler.HandlerDescriptor;

/**
 * Identifies a message handled by the {@code HandleMessageMiddleware} and stores the value the handler returned.
 *
 * <p>This is used by synchronous command buses expecting a return value, and by the retry logic to only execute handlers that didn't
 * succeed. The result is not sent to transports.
 */
public record HandledStamp(Object result, String handlerName) implements Stamp {

    public static HandledStamp fromDescriptor(HandlerDescriptor handler, Object result) {
        return new HandledStamp(result, handler.getName());
    }
}
