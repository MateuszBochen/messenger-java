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
import io.github.mateuszbochen.messenger.stamp.ErrorDetailsStamp;
import io.github.mateuszbochen.messenger.stamp.RedeliveryStamp;

import java.util.List;

public final class FailedMessagesShowCommand extends AbstractFailedMessagesCommand {

    public FailedMessagesShowCommand(FailedMessageRepository repository) {
        super(repository);
    }

    @Override
    public CommandDefinition getDefinition() {
        return withFilterOptions(CommandDefinition.of("messenger:failed:show", "Show one or more messages from the failure transport", "[<id>]")
            .option("max", null, "NUMBER", "Maximum number of messages to list (default: 50)")
            .option("stats", null, null, "Display the message count by class"));
    }

    @Override
    public int run(CommandInput input, CommandIo io) {
        FailedMessageFilter filter = getFilter(input);
        String transport = getTransport(input);
        printPendingCount(transport, io);
        checkListing(transport);
        if (!input.arguments().isEmpty()) {
            for (String id : input.arguments()) {
                printMessage(find(id, transport), input.isVerbose(), io);
            }

            return 0;
        }

        Integer max = MessageLister.max(input);
        List<Envelope> envelopes = repository.all(transport, filter, max);
        if (envelopes.isEmpty()) {
            io.line("No failed messages were found.");
        } else if (input.has("stats")) {
            MessageLister.printCountPerClass(envelopes, io);
        } else {
            io.table(List.of("Id", "Class", "Failed at", "Error"), envelopes.stream().map(envelope -> {
                RedeliveryStamp redelivery = envelope.last(RedeliveryStamp.class);
                ErrorDetailsStamp error = envelope.last(ErrorDetailsStamp.class);

                return List.of(MessageLister.id(envelope), MessageLister.className(envelope), redelivery == null ? "" : MessageLister.format(redelivery.redeliveredAt()),
                    error == null ? "" : String.valueOf(error.exceptionMessage()));
            }).toList());
            if (envelopes.size() == max) {
                io.note("Showing first %d messages.".formatted(max));
            }
        }

        return 0;
    }
}
