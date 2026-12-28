/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.middleware;

import io.github.mateuszbochen.messenger.Envelope;

/** A step of the handling of a message. One instance handles all messages, possibly from several threads. */
public interface Middleware {

    /** Handles the envelope, usually by calling {@code stack.next().handle(envelope, stack)} at some point. */
    Envelope handle(Envelope envelope, MiddlewareStack stack);
}
