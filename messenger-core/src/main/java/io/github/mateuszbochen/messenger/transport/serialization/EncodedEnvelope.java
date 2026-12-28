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

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * An envelope as transports carry it.
 *
 * @param body    the message
 * @param headers the type of the message and its stamps
 * @param extra   metadata added by the transport that received the message, e.g. the AMQP routing key. It is not produced by {@code encode()}
 *                and does not survive a round trip, so serializers must not require it to decode.
 */
public record EncodedEnvelope(String body, Map<String, String> headers, Map<String, Object> extra) {

    public EncodedEnvelope {
        body = body == null ? "" : body;
        headers = headers == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(headers));
        extra = extra == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(extra));
    }

    public EncodedEnvelope(String body, Map<String, String> headers) {
        this(body, headers, Map.of());
    }

    public String header(String name) {
        return headers.get(name);
    }

    public EncodedEnvelope withBody(String body) {
        return new EncodedEnvelope(body, headers, extra);
    }

    public EncodedEnvelope withHeaders(Map<String, String> headers) {
        return new EncodedEnvelope(body, headers, extra);
    }

    public EncodedEnvelope withHeader(String name, String value) {
        Map<String, String> changed = new LinkedHashMap<>(headers);
        changed.put(name, value);

        return withHeaders(changed);
    }

    public EncodedEnvelope withoutHeaders(String... names) {
        Map<String, String> changed = new LinkedHashMap<>(headers);
        List.of(names).forEach(changed::remove);

        return withHeaders(changed);
    }

    /** Leaves the content out, since it can be sensitive. */
    @Override
    public String toString() {
        return "EncodedEnvelope[type=" + headers.get("type") + "]";
    }
}
