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

import java.util.List;

public final class FailedMessagesRemoveCommand extends AbstractFailedMessagesCommand {

    public FailedMessagesRemoveCommand(FailedMessageRepository repository) {
        super(repository);
    }

    @Override
    public CommandDefinition getDefinition() {
        return withFilterOptions(CommandDefinition.of("messenger:failed:remove", "Remove given messages from the failure transport", "[<ids>...]")
            .option("all", null, null, "Remove all failed messages from the transport")
            .option("force", null, null, "Force the operation without confirmation"));
    }

    @Override
    public int run(CommandInput input, CommandIo io) {
        FailedMessageFilter filter = getFilter(input);
        String transport = getTransport(input);
        checkListing(transport);
        List<String> ids = input.arguments();
        if (input.has("all") && !(ids.isEmpty() && filter.isEmpty())) {
            throw new CommandException("You cannot use the \"--all\" option together with message ids or filters.");
        }
        if (!input.has("all") && ids.isEmpty() && filter.isEmpty()) {
            throw new CommandException("Please specify at least one message id. If you want to remove all failed messages, use the \"--all\" option.");
        }

        if (ids.isEmpty()) {
            List<Envelope> envelopes = repository.all(transport, filter, null);
            if (envelopes.isEmpty()) {
                io.line("No failed messages were found.");
            } else if (confirm("Do you want to permanently remove %d message(s)?".formatted(envelopes.size()), input, io)) {
                envelopes.forEach(envelope -> repository.remove(envelope, transport));
                io.line("%d message(s) were removed.".formatted(envelopes.size()));
            }

            return 0;
        }

        int exitCode = 0;
        for (String id : ids) {
            Envelope envelope = repository.find(id, transport);
            if (envelope == null) {
                io.note("[ERROR] The message with id \"%s\" was not found.".formatted(id));
                exitCode = 1;
                continue;
            }
            printMessage(envelope, input.isVerbose(), io);
            if (confirm("Do you want to permanently remove this message?", input, io)) {
                repository.remove(envelope, transport);
                io.line("Message with id %s removed.".formatted(id));
            } else {
                io.line("Message with id %s not removed.".formatted(id));
            }
        }

        return exitCode;
    }

    private static boolean confirm(String question, CommandInput input, CommandIo io) {
        if (input.has("force")) {
            return true;
        }
        if (!input.isInteractive()) {
            throw new CommandException("Use the \"--force\" option to remove messages when in non-interactive mode.");
        }

        return io.confirm(question);
    }
}
