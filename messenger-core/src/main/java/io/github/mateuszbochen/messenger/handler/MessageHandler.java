/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.handler;

/**
 * Handles the messages of a type.
 *
 * <p>One instance handles all messages, possibly from several threads, so it must be thread-safe.
 *
 * @param <M> the message type, which can be a parent class or an interface of the messages
 * @param <R> the result type, {@link Void} when there is none
 */
@FunctionalInterface
public interface MessageHandler<M, R> {

    R handle(M message) throws Exception;
}
