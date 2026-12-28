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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.exception.ClaimCheckNotFoundException;
import io.github.mateuszbochen.messenger.exception.ClaimCheckStorageException;
import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import io.github.mateuszbochen.messenger.exception.MessageDecodingFailedException;
import io.github.mateuszbochen.messenger.stamp.BusNameStamp;
import io.github.mateuszbochen.messenger.util.Hashing;
import io.github.mateuszbochen.messenger.util.KeyValueStore;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Stores oversized encoded envelopes in a {@link KeyValueStore}, and sends a reference to them.
 *
 * <p>The store must keep the claims for the complete lifetime of the messages, failure transport included: this class never removes them, since
 * a message can be decoded several times.
 *
 * <p>When using a {@link SigningSerializer}, pass it as the inner serializer. Wrapping this serializer in a SigningSerializer would sign only the
 * claim reference: the stored envelope would remain unsigned.
 */
public final class ClaimCheckSerializer implements MessageSerializer {

    private static final String HEADER = "X-Messenger-Claim-Check";
    private static final String TYPE_HEADER = "X-Messenger-Claim-Check-Type";
    private static final String BUS_HEADER = "X-Messenger-Claim-Check-Bus";

    private final MessageSerializer inner;
    private final KeyValueStore store;
    private final int maxSize;
    private final ObjectMapper json = new ObjectMapper();

    /** @param maxSize maximum encoded envelope size in bytes */
    public ClaimCheckSerializer(MessageSerializer inner, KeyValueStore store, int maxSize) {
        if (maxSize <= 0) {
            throw new InvalidArgumentException("The claim check maximum size must be greater than zero.");
        }
        this.inner = inner;
        this.store = store;
        this.maxSize = maxSize;
    }

    @Override
    public EncodedEnvelope encode(Envelope envelope) {
        EncodedEnvelope encoded = inner.encode(envelope);
        // a claim that could not be retrieved is sent again with its reference, which the payload never left
        if (getSize(encoded) <= maxSize || envelope.getMessage() instanceof MessageDecodingFailedException failure && "1".equals(failure.getEncodedEnvelope().header(HEADER))) {
            return encoded;
        }
        ObjectNode content = json.createObjectNode().put("body", encoded.body());
        content.set("headers", json.valueToTree(encoded.headers()));
        String data = content.toString();
        String id = Hashing.randomId();

        Map<String, String> headers = new LinkedHashMap<>();
        headers.put(HEADER, "1");
        headers.put(TYPE_HEADER, envelope.getMessage().getClass().getName());
        // the stamps stay in the claim: a failure to retrieve it still needs the bus of the message
        BusNameStamp busName = envelope.last(BusNameStamp.class);
        if (busName != null) {
            headers.put(BUS_HEADER, busName.busName());
        }
        EncodedEnvelope claim = new EncodedEnvelope(reference(id, Hashing.sha256(data)), headers);
        if (getSize(claim) > maxSize) {
            throw new ClaimCheckStorageException("The claim check reference is larger than the configured maximum size of %d bytes.".formatted(maxSize));
        }
        try {
            store.put(id, data);
        } catch (RuntimeException e) {
            throw new ClaimCheckStorageException("Unable to store the claim check.", e);
        }

        return claim;
    }

    @Override
    public Envelope decode(EncodedEnvelope encodedEnvelope) {
        // a failure to retrieve a claim that is sent again keeps the headers of the reference, and gets a "type" header that a reference never has:
        // the inner serializer decodes it then, with its stamps, and the failure carries the reference to retrieve on replay
        if (!"1".equals(encodedEnvelope.header(HEADER)) || encodedEnvelope.header(JacksonMessageSerializer.TYPE_HEADER) != null) {
            return inner.decode(encodedEnvelope);
        }

        // nothing signs the reference: its failure keeps only what encode() writes in one, as a failure transport
        // signs the failure and reads back the stamps of its headers or the message of its body
        Map<String, String> headers = new LinkedHashMap<>(encodedEnvelope.headers());
        headers.keySet().retainAll(Set.of(HEADER, TYPE_HEADER, BUS_HEADER));
        EncodedEnvelope reference = new EncodedEnvelope("null", headers, encodedEnvelope.extra());
        String busName = headers.get(BUS_HEADER);

        EncodedEnvelope claimed;
        try {
            JsonNode claim = json.readTree(encodedEnvelope.body());
            if (!claim.path("id").isTextual() || !claim.path("digest").isTextual()) {
                throw new ClaimCheckStorageException("The claim check reference is invalid.");
            }
            String id = claim.get("id").textValue();
            String digest = claim.get("digest").textValue();
            reference = reference.withBody(reference(id, digest));
            claimed = retrieve(id, digest);
        } catch (JsonProcessingException | RuntimeException e) {
            Envelope failure = MessageDecodingFailedException.wrap(reference, e.getMessage(), e);

            return busName == null ? failure : failure.with(new BusNameStamp(busName));
        }

        Envelope envelope = inner.decode(new EncodedEnvelope(claimed.body(), claimed.headers(), encodedEnvelope.extra()));
        // nothing signs the reference: the bus it names must be the one of the claimed envelope
        BusNameStamp claimedBusName = envelope.last(BusNameStamp.class);
        if (busName != null && claimedBusName != null && !busName.equals(claimedBusName.busName())) {
            return MessageDecodingFailedException.wrap(reference, "The claim check integrity check failed: the reference names another bus than the claimed envelope.", null);
        }

        return envelope;
    }

    private String reference(String id, String digest) {
        return json.createObjectNode().put("id", id).put("digest", digest).toString();
    }

    private EncodedEnvelope retrieve(String id, String digest) throws JsonProcessingException {
        String data;
        try {
            data = store.get(id);
        } catch (RuntimeException e) {
            throw new ClaimCheckStorageException("Unable to retrieve the claim check.", e);
        }
        if (data == null) {
            throw new ClaimCheckNotFoundException(id);
        }
        if (!Hashing.equalsConstantTime(Hashing.sha256(data), digest)) {
            throw new ClaimCheckStorageException("The claim check integrity check failed.");
        }
        JsonNode content = json.readTree(data);
        if (!content.path("body").isTextual() || !content.path("headers").isObject()) {
            throw new ClaimCheckStorageException("The claimed envelope is invalid.");
        }
        Map<String, String> headers = new LinkedHashMap<>();
        content.get("headers").fields().forEachRemaining(header -> headers.put(header.getKey(), header.getValue().asText()));

        return new EncodedEnvelope(content.get("body").textValue(), headers);
    }

    private static int getSize(EncodedEnvelope encodedEnvelope) {
        int size = length(encodedEnvelope.body());
        for (Map.Entry<String, String> header : encodedEnvelope.headers().entrySet()) {
            size += length(header.getKey()) + length(header.getValue());
        }

        return size;
    }

    private static int length(String value) {
        return value == null ? 0 : value.getBytes(StandardCharsets.UTF_8).length;
    }
}
