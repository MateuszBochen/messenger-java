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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.mateuszbochen.messenger.transport.MessageCountAware;
import io.github.mateuszbochen.messenger.transport.Receiver;
import io.github.mateuszbochen.messenger.util.ServiceLocator;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class StatsCommand implements Command {

    private final ServiceLocator<? extends Receiver> transports;

    public StatsCommand(ServiceLocator<? extends Receiver> transports) {
        this.transports = transports;
    }

    @Override
    public CommandDefinition getDefinition() {
        return CommandDefinition.of("messenger:stats", "Show the message count for one or more transports", "[<transports>...]")
            .option("format", null, "FORMAT", "The output format: txt or json (default: txt)");
    }

    @Override
    public int run(CommandInput input, CommandIo io) {
        String format = Objects.requireNonNullElse(input.get("format"), "txt");
        if (!Set.of("txt", "json").contains(format)) {
            throw new CommandException("Invalid output format.");
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        List<String> uncountable = new ArrayList<>();
        for (String name : input.arguments().isEmpty() ? transports.names() : input.arguments()) {
            if (!transports.has(name)) {
                io.note("The \"%s\" transport does not exist.".formatted(name));
            } else if (transports.get(name) instanceof MessageCountAware countAware) {
                counts.put(name, countAware.getMessageCount());
            } else {
                uncountable.add(name);
            }
        }

        if (format.equals("json")) {
            ObjectNode json = new ObjectMapper().createObjectNode();
            ObjectNode node = json.putObject("transports");
            counts.forEach((name, count) -> node.putObject(name).put("count", count));
            if (!uncountable.isEmpty()) {
                uncountable.forEach(json.putArray("uncountable_transports")::add);
            }
            io.line(json.toPrettyString());

            return 0;
        }
        io.table(List.of("Transport", "Count"), counts.entrySet().stream().map(entry -> List.of(entry.getKey(), entry.getValue().toString())).toList());
        if (!uncountable.isEmpty()) {
            io.note("Unable to get message count for the following transports: \"%s\".".formatted(String.join("\", \"", uncountable)));
        }

        return 0;
    }
}
