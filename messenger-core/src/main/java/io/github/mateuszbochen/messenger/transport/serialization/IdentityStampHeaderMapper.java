/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.transport.serialization;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.stamp.CausationStamp;
import io.github.mateuszbochen.messenger.stamp.CorrelationStamp;
import io.github.mateuszbochen.messenger.stamp.MessageIdStamp;
import io.github.mateuszbochen.messenger.stamp.Stamp;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Maps the identity stamps of a message to the {@code message_id}, {@code correlation_id} and {@code causation_id} headers, and back. */
public final class IdentityStampHeaderMapper implements StampHeaderMapper {

    @Override
    public Map<String, String> toHeaders(Envelope envelope) {
        Map<String, String> headers = new LinkedHashMap<>();
        MessageIdStamp messageId = envelope.last(MessageIdStamp.class);
        if (messageId != null) {
            headers.put("message_id", messageId.id());
        }
        CorrelationStamp correlation = envelope.last(CorrelationStamp.class);
        if (correlation != null) {
            headers.put("correlation_id", correlation.id());
        }
        CausationStamp causation = envelope.last(CausationStamp.class);
        if (causation != null) {
            headers.put("causation_id", causation.id());
        }

        return headers;
    }

    @Override
    public List<Stamp> toStamps(Map<String, String> headers) {
        List<Stamp> stamps = new ArrayList<>();
        add(stamps, headers.get("message_id"), MessageIdStamp::new);
        add(stamps, headers.get("correlation_id"), CorrelationStamp::new);
        add(stamps, headers.get("causation_id"), CausationStamp::new);

        return stamps;
    }

    private static void add(List<Stamp> stamps, String id, Function<String, Stamp> factory) {
        if (id != null && !id.isEmpty()) {
            stamps.add(factory.apply(id));
        }
    }
}
