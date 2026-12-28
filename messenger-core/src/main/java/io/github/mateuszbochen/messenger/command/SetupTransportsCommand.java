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

import io.github.mateuszbochen.messenger.inbox.Inbox;
import io.github.mateuszbochen.messenger.transport.Receiver;
import io.github.mateuszbochen.messenger.transport.SetupableTransport;
import io.github.mateuszbochen.messenger.util.ServiceLocator;
import io.github.mateuszbochen.messenger.util.Throwables;

import java.util.Collection;

public final class SetupTransportsCommand implements Command {

    private final ServiceLocator<? extends Receiver> transports;
    private final ServiceLocator<? extends Inbox> inboxes;

    /** Both locators are keyed by transport name. */
    public SetupTransportsCommand(ServiceLocator<? extends Receiver> transports, ServiceLocator<? extends Inbox> inboxes) {
        this.transports = transports;
        this.inboxes = inboxes;
    }

    @Override
    public CommandDefinition getDefinition() {
        return CommandDefinition.of("messenger:setup-transports", "Prepare the required infrastructure for the transports", "[<transport>]");
    }

    @Override
    public int run(CommandInput input, CommandIo io) {
        Collection<String> names = input.arguments().isEmpty() ? transports.names() : input.arguments();
        for (String name : names) {
            if (!transports.has(name)) {
                throw new CommandException("The \"%s\" transport does not exist.".formatted(name));
            }
            if (!setup(transports.get(name), "\"%s\" transport".formatted(name), io)) {
                io.note("The \"%s\" transport does not support setup.".formatted(name));
            }
            if (inboxes.has(name)) {
                setup(inboxes.get(name), "inbox of the \"%s\" transport".formatted(name), io);
            }
        }

        return 0;
    }

    private static boolean setup(Object service, String description, CommandIo io) {
        if (!(service instanceof SetupableTransport setupable)) {
            return false;
        }
        try {
            setupable.setup();
        } catch (RuntimeException e) {
            throw new CommandException("An error occurred while setting up the %s: %s".formatted(description, Throwables.describe(e)), e);
        }
        io.line("The %s was set up successfully.".formatted(description));

        return true;
    }
}
