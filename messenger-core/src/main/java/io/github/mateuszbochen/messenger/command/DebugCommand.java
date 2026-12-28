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

import io.github.mateuszbochen.messenger.handler.HandlerDescriptor;
import io.github.mateuszbochen.messenger.handler.HandlerOptions;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Lists the handlers of the buses. */
public final class DebugCommand implements Command {

    private final Map<String, Map<String, List<HandlerDescriptor>>> handlers;

    /** @param handlers the handlers by message type, by bus name */
    public DebugCommand(Map<String, Map<String, List<HandlerDescriptor>>> handlers) {
        this.handlers = handlers;
    }

    @Override
    public CommandDefinition getDefinition() {
        return CommandDefinition.of("debug:messenger", "List messages you can dispatch using the message buses", "[<bus>]");
    }

    @Override
    public int run(CommandInput input, CommandIo io) {
        Collection<String> buses = input.arguments().isEmpty() ? handlers.keySet() : input.arguments();
        for (String bus : buses) {
            if (!handlers.containsKey(bus)) {
                throw new CommandException("Bus \"%s\" does not exist. Known buses are \"%s\".".formatted(bus, String.join("\", \"", handlers.keySet())));
            }
            io.line(bus);
            if (handlers.get(bus).isEmpty()) {
                io.line("  No handled message found in bus \"%s\".".formatted(bus));
            }
            new TreeMap<>(handlers.get(bus)).forEach((type, descriptors) -> {
                io.line("  " + type);
                descriptors.forEach(descriptor -> io.line("      handled by " + descriptor.getName() + describe(descriptor.getOptions())));
            });
        }

        return 0;
    }

    private static String describe(HandlerOptions options) {
        List<String> parts = new ArrayList<>();
        if (options.fromTransport() != null) {
            parts.add("from transport " + options.fromTransport());
        }
        if (options.priority() != 0) {
            parts.add("priority " + options.priority());
        }
        if (options.sign()) {
            parts.add("signed");
        }

        return parts.isEmpty() ? "" : " (when " + String.join(", ", parts) + ")";
    }
}
