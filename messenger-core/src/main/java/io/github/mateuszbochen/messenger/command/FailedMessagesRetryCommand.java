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
import io.github.mateuszbochen.messenger.MessageBus;
import io.github.mateuszbochen.messenger.event.EventDispatcher;
import io.github.mateuszbochen.messenger.event.SimpleEventDispatcher;
import io.github.mateuszbochen.messenger.event.WorkerMessageFailedEvent;
import io.github.mateuszbochen.messenger.event.WorkerMessageReceivedEvent;
import io.github.mateuszbochen.messenger.event.WorkerMessageSkipEvent;
import io.github.mateuszbochen.messenger.failure.FailedMessageFilter;
import io.github.mateuszbochen.messenger.failure.FailedMessageRepository;
import io.github.mateuszbochen.messenger.listener.StopWorkerOnMessageLimitListener;
import io.github.mateuszbochen.messenger.stamp.ReceivedStamp;
import io.github.mateuszbochen.messenger.stamp.SentToFailureTransportStamp;
import io.github.mateuszbochen.messenger.stamp.TrustStamp;
import io.github.mateuszbochen.messenger.transport.ListableReceiver;
import io.github.mateuszbochen.messenger.transport.Receiver;
import io.github.mateuszbochen.messenger.transport.ReleasableReceiver;
import io.github.mateuszbochen.messenger.transport.SingleMessageReceiver;
import io.github.mateuszbochen.messenger.worker.Worker;
import io.github.mateuszbochen.messenger.worker.WorkerOptions;

import java.util.List;

/** Handles failed messages again in the thread of the command, or sends them back to their transports. */
public final class FailedMessagesRetryCommand extends AbstractFailedMessagesCommand {

    private static final String RETRY = "retry";
    private static final String DELETE = "delete";
    private static final String SKIP = "skip";

    private final MessageBus messageBus;
    private final EventDispatcher eventDispatcher;
    private volatile Worker worker;
    private volatile boolean stopped;

    public FailedMessagesRetryCommand(FailedMessageRepository repository, MessageBus messageBus, EventDispatcher eventDispatcher) {
        super(repository);
        this.messageBus = messageBus;
        this.eventDispatcher = eventDispatcher;
    }

    @Override
    public CommandDefinition getDefinition() {
        return withFilterOptions(CommandDefinition.of("messenger:failed:retry", "Retry one or more messages from the failure transport", "[<ids>...]")
            .option("force", null, null, "Force action without confirmation")
            .option("redispatch", null, null, "Redispatch messages to their configured transport instead of handling them synchronously"));
    }

    @Override
    public int run(CommandInput input, CommandIo io) {
        FailedMessageFilter filter = getFilter(input);
        String transport = getTransport(input);
        printPendingCount(transport, io);
        if (input.arguments().isEmpty() && filter.isEmpty() && !input.isInteractive()) {
            throw new CommandException("Message id must be passed when in non-interactive mode.");
        }
        if (!input.has("force") && !input.isInteractive()) {
            throw new CommandException("Use the \"--force\" option to retry messages when in non-interactive mode.");
        }

        Receiver receiver = repository.getReceiver(transport);
        if (input.arguments().isEmpty() && filter.isEmpty() && !(receiver instanceof ListableReceiver)) {
            // messages can only be received one by one
            Outcome outcome;
            do {
                outcome = process(receiver, transport, input, io);
            } while (!stopped && outcome.received && !outcome.failed);

            return outcome.failed ? 1 : 0;
        }

        checkListing(transport);
        List<String> ids = input.arguments();
        if (ids.isEmpty()) {
            // a message that fails again, or that is skipped, gets a new id: it is not part of this list
            ids = repository.all(transport, filter, null).stream().map(MessageLister::id).toList();
            if (ids.isEmpty()) {
                io.line("No failed messages were found.");

                return 0;
            }
        }
        boolean failed = false;
        for (String id : ids) {
            if (stopped) {
                break;
            }
            failed |= process(new SingleMessageReceiver(receiver, find(id, transport)), transport, input, io).failed;
        }
        if (!failed && !stopped) {
            io.line("All done!");
        }

        return failed ? 1 : 0;
    }

    @Override
    public void stop() {
        stopped = true;
        Worker running = worker;
        if (running != null) {
            running.stop();
        }
    }

    private static final class Outcome {
        private boolean received;
        private boolean failed;
    }

    private Outcome process(Receiver receiver, String transport, CommandInput input, CommandIo io) {
        Outcome outcome = new Outcome();
        SimpleEventDispatcher dispatcher = SimpleEventDispatcher.scopedFrom(eventDispatcher);
        dispatcher.addSubscriber(new StopWorkerOnMessageLimitListener(1));
        dispatcher.addListener(WorkerMessageFailedEvent.class, event -> {
            outcome.failed = true;
            io.note("[ERROR] The message failed again: " + event.getThrowable().getMessage());
        });
        dispatcher.addListener(WorkerMessageReceivedEvent.class, event -> {
            outcome.received = true;
            Envelope envelope = event.getEnvelope();
            printMessage(envelope, input.isVerbose(), io);
            String action = input.has("force") ? RETRY : io.choose("Please select an action", List.of(RETRY, DELETE, SKIP));
            if (action.equals(RETRY) && !input.has("redispatch")) {
                return;
            }
            event.setShouldHandle(false);
            if (action.equals(RETRY)) {
                try {
                    messageBus.dispatch(FailedMessageRepository.prepareForRedispatch(envelope));
                } catch (RuntimeException e) {
                    outcome.failed = true;
                    if (receiver instanceof ReleasableReceiver releasable) {
                        releasable.release(envelope);
                    }
                    io.note("[ERROR] The message could not be redispatched and was kept in the failure transport: " + e.getMessage());

                    return;
                }
                receiver.ack(envelope);

                return;
            }
            if (action.equals(SKIP)) {
                skip(dispatcher, envelope, transport);
            }
            receiver.reject(envelope);
        });

        Worker created = Worker.builder(messageBus).receiver(transport, receiver).eventDispatcher(dispatcher).build();
        worker = created;
        try {
            if (stopped) {
                created.stop();
            }
            created.run(WorkerOptions.DEFAULTS.withStopWhenEmpty(true));
        } finally {
            worker = null;
        }

        return outcome;
    }

    private static void skip(EventDispatcher dispatcher, Envelope envelope, String transport) {
        SentToFailureTransportStamp failure = envelope.last(SentToFailureTransportStamp.class);
        // the worker adds the ReceivedStamp after this listener: without a TrustStamp, the message would look dispatched in this process
        Envelope skipped = envelope.has(TrustStamp.class) ? envelope : envelope.with(TrustStamp.untrusted());
        dispatcher.dispatch(new WorkerMessageSkipEvent(skipped.with(new ReceivedStamp(transport)), failure == null ? transport : failure.originalReceiverName()));
    }
}
