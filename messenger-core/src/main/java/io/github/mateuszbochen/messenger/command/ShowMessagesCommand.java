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

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.failure.FailedMessageFilter;
import io.github.mateuszbochen.messenger.failure.FailedMessageRepository;
import io.github.mateuszbochen.messenger.transport.Receiver;
import io.github.mateuszbochen.messenger.util.ServiceLocator;

import java.util.List;

public final class ShowMessagesCommand implements Command {

    private final ServiceLocator<? extends Receiver> transports;

    public ShowMessagesCommand(ServiceLocator<? extends Receiver> transports) {
        this.transports = transports;
    }

    @Override
    public CommandDefinition getDefinition() {
        return CommandDefinition.of("messenger:show", "Show one or more pending messages from a transport", "<transport> [<id>]")
            .option("max", null, "NUMBER", "Maximum number of messages to list (default: 50)")
            .option("stats", null, null, "Display the message count by class")
            .option("class-filter", null, "CLASS", "Filter by a specific class name");
    }

    @Override
    public int run(CommandInput input, CommandIo io) {
        if (input.arguments().isEmpty()) {
            throw new CommandException("Please pass the name of the transport to inspect. Valid transports are: %s.".formatted(String.join(", ", transports.names())));
        }
        String transportName = input.arguments().get(0);
        String id = input.arguments().size() > 1 ? input.arguments().get(1) : null;
        FailedMessageFilter filter = new FailedMessageFilter(input.get("class-filter"), null, null);
        if (id != null && (!filter.isEmpty() || input.has("stats"))) {
            throw new CommandException("You cannot specify a message id when using the \"--stats\" or \"--class-filter\" options.");
        }
        if (!transports.has(transportName)) {
            throw new CommandException("The \"%s\" transport does not exist. Valid transports are: %s.".formatted(transportName, String.join(", ", transports.names())));
        }
        FailedMessageRepository repository = new FailedMessageRepository(transports, transportName, null);
        if (!repository.supportsListing(null)) {
            throw new CommandException("The \"%s\" transport does not support listing or showing specific messages.".formatted(transportName));
        }

        if (id != null) {
            Envelope envelope = repository.find(id, null);
            if (envelope == null) {
                throw new CommandException("The message \"%s\" was not found.".formatted(id));
            }
            io.table(List.of(), List.of(List.of("Class", MessageLister.className(envelope)), List.of("Message Id", MessageLister.id(envelope))));
            if (input.isVerbose()) {
                MessageLister.printContent(envelope, io);
            } else {
                io.note("Re-run command with -v to see more message details.");
            }

            return 0;
        }

        Integer max = MessageLister.max(input);
        List<Envelope> envelopes = repository.all(null, filter, max);
        if (envelopes.isEmpty()) {
            io.line("No pending messages were found.");
        } else if (input.has("stats")) {
            MessageLister.printCountPerClass(envelopes, io);
        } else {
            io.table(List.of("Id", "Class"), envelopes.stream().map(envelope -> List.of(MessageLister.id(envelope), MessageLister.className(envelope))).toList());
            if (envelopes.size() == max) {
                io.note("Showing first %d messages.".formatted(max));
            }
        }

        return 0;
    }
}
