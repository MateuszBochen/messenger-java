/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.command;

/** A command of {@link MessengerConsole}. */
public interface Command {

    CommandDefinition getDefinition();

    /** @return the exit code */
    int run(CommandInput input, CommandIo io);

    /** Asks a running command to end, from another thread. */
    default void stop() {
    }
}
