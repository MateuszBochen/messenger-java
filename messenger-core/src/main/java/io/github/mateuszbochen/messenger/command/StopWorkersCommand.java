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

import io.github.mateuszbochen.messenger.WorkerRestarter;

import java.util.List;

public final class StopWorkersCommand implements Command {

    private final WorkerRestarter restarter;

    public StopWorkersCommand(WorkerRestarter restarter) {
        this.restarter = restarter;
    }

    @Override
    public CommandDefinition getDefinition() {
        return CommandDefinition.of("messenger:stop-workers", "Stop workers after their current message", "[<transports whose workers to stop, all when omitted>...]");
    }

    @Override
    public int run(CommandInput input, CommandIo io) {
        List<String> receivers = input.arguments();
        restarter.restart(receivers.toArray(String[]::new));
        io.line(receivers.isEmpty() ? "Signal successfully sent to stop any running workers."
            : "Signal successfully sent to stop the workers that consume \"%s\".".formatted(String.join("\", \"", receivers)));

        return 0;
    }
}
