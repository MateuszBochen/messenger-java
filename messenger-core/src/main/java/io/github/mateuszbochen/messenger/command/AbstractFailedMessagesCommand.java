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
import io.github.mateuszbochen.messenger.stamp.SentToFailureTransportStamp;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

abstract class AbstractFailedMessagesCommand implements Command {

    protected final FailedMessageRepository repository;

    AbstractFailedMessagesCommand(FailedMessageRepository repository) {
        this.repository = repository;
    }

    static CommandDefinition withFilterOptions(CommandDefinition definition) {
        return definition
            .option("transport", null, "NAME", "Use a specific failure transport instead of the global one")
            .option("class-filter", null, "CLASS", "Filter by a specific class name")
            .option("failed-after", null, "TIME", "Only select messages that failed at or after this time: a date, a date and time, or an age like 1h or 2d")
            .option("failed-before", null, "TIME", "Only select messages that failed at or before this time");
    }

    String getTransport(CommandInput input) {
        String transport = input.get("transport") == null ? repository.getGlobalTransportName() : input.get("transport");
        // checks that it exists
        repository.getReceiver(transport);

        return transport;
    }

    FailedMessageFilter getFilter(CommandInput input) {
        FailedMessageFilter filter = new FailedMessageFilter(input.get("class-filter"), getTime(input, "failed-after"), getTime(input, "failed-before"));
        if (!input.arguments().isEmpty() && !filter.isEmpty()) {
            throw new CommandException("You cannot specify message ids when using the \"--class-filter\", \"--failed-after\" or \"--failed-before\" options.");
        }

        return filter;
    }

    void checkListing(String transport) {
        if (!repository.supportsListing(transport)) {
            throw new CommandException("The \"%s\" receiver does not support listing or finding specific messages.".formatted(transport));
        }
    }

    Envelope find(String id, String transport) {
        Envelope envelope = repository.find(id, transport);
        if (envelope == null) {
            throw new CommandException("The message \"%s\" was not found.".formatted(id));
        }

        return envelope;
    }

    void printPendingCount(String transport, CommandIo io) {
        Integer count = repository.count(transport);
        if (count != null) {
            io.note(count == 1 ? "There is 1 message pending in the failure transport." : "There are %d messages pending in the failure transport.".formatted(count));
        }
    }

    void printMessage(Envelope envelope, boolean verbose, CommandIo io) {
        ErrorDetailsStamp error = envelope.last(ErrorDetailsStamp.class);
        SentToFailureTransportStamp failure = envelope.last(SentToFailureTransportStamp.class);
        List<RedeliveryStamp> redeliveries = envelope.all(RedeliveryStamp.class);
        List<List<String>> rows = new ArrayList<>();
        rows.add(List.of("Class", MessageLister.className(envelope)));
        rows.add(List.of("Message Id", MessageLister.id(envelope)));
        if (failure == null) {
            io.note("Message does not appear to have been sent to this transport after failing");
        } else {
            rows.add(List.of("Failed at", redeliveries.isEmpty() ? "" : MessageLister.format(redeliveries.get(redeliveries.size() - 1).redeliveredAt())));
            rows.add(List.of("Error", error == null ? "" : String.valueOf(error.exceptionMessage())));
            rows.add(List.of("Error Class", error == null ? "(unknown)" : error.exceptionClass()));
            rows.add(List.of("Transport", failure.originalReceiverName()));
        }
        io.table(List.of(), rows);
        io.line("Message history:");
        redeliveries.forEach(stamp -> io.line("  * Message failed at %s and was redelivered".formatted(MessageLister.format(stamp.redeliveredAt()))));
        if (!verbose) {
            io.note("Re-run command with -v to see more message & error details.");

            return;
        }
        MessageLister.printContent(envelope, io);
        io.line("Exception:");
        for (ErrorDetailsStamp.FlattenedException e = error == null ? null : error.flattenedException(); e != null; e = e.previous()) {
            io.line("  %s: %s at %s:%d".formatted(e.className(), e.message(), e.file(), e.line()));
        }
    }

    private static Instant getTime(CommandInput input, String option) {
        String value = input.get(option);

        return value == null ? null : parseTime(value, option, Instant.now());
    }

    static Instant parseTime(String value, String option, Instant now) {
        Matcher age = Pattern.compile("(\\d+)([smhd])").matcher(value);
        try {
            if (age.matches()) {
                long amount = Long.parseLong(age.group(1));

                return now.minus(switch (age.group(2)) {
                    case "s" -> Duration.ofSeconds(amount);
                    case "m" -> Duration.ofMinutes(amount);
                    case "h" -> Duration.ofHours(amount);
                    default -> Duration.ofDays(amount);
                });
            }
            if (value.matches("\\d{4}-\\d{2}-\\d{2}")) {
                return LocalDate.parse(value).atStartOfDay(ZoneId.systemDefault()).toInstant();
            }
            if (value.matches(".*(Z|[+-]\\d{2}:\\d{2})")) {
                return DateTimeFormatter.ISO_OFFSET_DATE_TIME.parse(value, Instant::from);
            }

            return LocalDateTime.parse(value.replace(' ', 'T')).atZone(ZoneId.systemDefault()).toInstant();
        } catch (DateTimeParseException | NumberFormatException e) {
            throw new CommandException("The value of the \"--%s\" option is not a valid date: \"%s\".".formatted(option, value), e);
        }
    }
}
