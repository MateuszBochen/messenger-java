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

import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Runs the commands by name. */
public final class MessengerConsole {

    private static final String LIST = "messenger:list";

    private final Map<String, Command> commands = new LinkedHashMap<>();
    private final CommandIo io;
    private volatile Command running;

    public MessengerConsole(List<? extends Command> commands, CommandIo io) {
        commands.forEach(command -> this.commands.put(command.getDefinition().name(), command));
        this.io = io;
    }

    /** Tells whether the command line of an application is meant for this console. */
    public static boolean supports(String... args) {
        return args.length > 0 && (args[0].startsWith("messenger:") || args[0].equals("debug:messenger"));
    }

    /**
     * @param args the name of the command, then its arguments
     *
     * @return the exit code
     */
    public int run(String... args) {
        String name = args.length == 0 ? LIST : args[0];
        List<String> rest = args.length == 0 ? List.of() : List.of(args).subList(1, args.length);
        Command command = commands.get(name);
        if (command == null) {
            if (!name.equals(LIST)) {
                io.note("Command \"%s\" is not defined.".formatted(name));
            }
            io.line("Available commands:");
            io.table(List.of(), commands.values().stream().map(Command::getDefinition).map(definition -> List.of(definition.name(), definition.description())).toList());

            return name.equals(LIST) ? 0 : 1;
        }
        if (rest.contains("--help") || rest.contains("-h")) {
            printHelp(command.getDefinition());

            return 0;
        }
        running = command;
        try {
            return command.run(CommandInput.parse(command.getDefinition(), rest), io);
        } catch (CommandException | InvalidArgumentException e) {
            io.note("[ERROR] " + e.getMessage());

            return 1;
        } finally {
            running = null;
        }
    }

    /** Asks the running command to end, from another thread. */
    public void stop() {
        Command command = running;
        if (command != null) {
            command.stop();
        }
    }

    private void printHelp(CommandDefinition definition) {
        io.line(definition.description());
        io.line("");
        io.line("Usage: %s [options] %s".formatted(definition.name(), definition.usage()));
        if (!definition.options().isEmpty()) {
            io.line("");
            io.line("Options:");
            List<List<String>> rows = new ArrayList<>();
            definition.options().forEach((name, option) -> rows.add(List.of(
                (option.shortcut() == null ? "" : "-" + option.shortcut() + ", ") + "--" + name + (option.value() == null ? "" : "=" + option.value()), option.description())));
            io.table(List.of(), rows);
        }
    }
}
