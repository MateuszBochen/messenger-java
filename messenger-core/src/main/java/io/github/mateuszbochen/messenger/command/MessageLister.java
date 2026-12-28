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

import com.fasterxml.jackson.core.JsonProcessingException;
import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.exception.MessageDecodingFailedException;
import io.github.mateuszbochen.messenger.failure.FailedMessageRepository;
import io.github.mateuszbochen.messenger.stamp.ErrorDetailsStamp;
import io.github.mateuszbochen.messenger.stamp.NonSendableStamp;
import io.github.mateuszbochen.messenger.transport.serialization.JsonMappers;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Prints lists of messages. */
final class MessageLister {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    private MessageLister() {
    }

    static void printCountPerClass(List<Envelope> envelopes, CommandIo io) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        envelopes.forEach(envelope -> counts.merge(className(envelope), 1, Integer::sum));
        io.table(List.of("Class", "Count"), counts.entrySet().stream().map(entry -> List.of(entry.getKey(), entry.getValue().toString())).toList());
    }

    /** Prints the content of a message and its stamps. */
    static void printContent(Envelope envelope, CommandIo io) {
        io.line("Message:");
        io.line(dump(envelope.getMessage()));
        io.line("Stamps:");
        envelope.withoutStampsOfType(NonSendableStamp.class).withoutAll(ErrorDetailsStamp.class).allStamps()
            .forEach(stamp -> io.line(stamp.getClass().getName() + " " + dump(stamp)));
    }

    static String className(Envelope envelope) {
        return envelope.getMessage().getClass().getName();
    }

    static String id(Envelope envelope) {
        return String.valueOf(FailedMessageRepository.getMessageId(envelope));
    }

    static String format(Instant instant) {
        return TIME.format(instant);
    }

    static Integer max(CommandInput input) {
        Integer max = input.getPositiveInt("max");

        // the statistics cover all messages by default
        return max == null && !input.has("stats") ? Integer.valueOf(50) : max;
    }

    private static String dump(Object value) {
        if (value instanceof MessageDecodingFailedException failure) {
            return "The message could not be decoded: %s%nHeaders: %s%nBody: %s".formatted(failure.getMessage(), failure.getEncodedEnvelope().headers(), failure.getEncodedEnvelope().body());
        }
        try {
            return JsonMappers.create().writerWithDefaultPrettyPrinter().writeValueAsString(value);
        } catch (JsonProcessingException e) {
            return value.toString();
        }
    }
}
