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

/** Receives the timing events of {@link TraceableMiddleware}, to connect it to a profiler or to a metrics library. */
public interface Stopwatch {

    /** Called in the thread that handles the message; events of one thread never overlap for a given stack. */
    void start(String event, String category);

    void stop(String event);
}
