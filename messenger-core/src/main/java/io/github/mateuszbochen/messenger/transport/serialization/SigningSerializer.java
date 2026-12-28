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
import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import io.github.mateuszbochen.messenger.exception.InvalidMessageSignatureException;
import io.github.mateuszbochen.messenger.exception.MessageDecodingFailedException;
import io.github.mateuszbochen.messenger.exception.UnrecoverableMessageHandlingException;
import io.github.mateuszbochen.messenger.stamp.TrustStamp;
import io.github.mateuszbochen.messenger.stamp.UnverifiedDecodingFailureStamp;
import io.github.mateuszbochen.messenger.util.Hashing;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Signs every message, and refuses a message without a valid signature before reading it.
 *
 * <p>The signature covers the body and the headers, stamps included. When combined with {@link ClaimCheckSerializer}, this serializer must be
 * the inner one.
 */
public final class SigningSerializer implements MessageSerializer {

    private static final String SIGNATURE_HEADER = "Body-Sign";
    private static final String ALGORITHM_HEADER = "Sign-Algo";
    // marks a message that is signed although nothing verified it: the signature covers this header, so that adding or removing it breaks the signature
    private static final String UNVERIFIED_HEADER = "Sign-Trust";
    // Lists the headers the signature covers, in addition to the headers that describe the message, which are signed whenever present.
    // Transports add headers of their own, so the other headers that are not listed are dropped instead of breaking the signature.
    private static final String SIGNED_HEADERS = "Sign-Headers";
    // never signed: some transports move it to a property of their own, and the serializers read the format from their configuration instead
    private static final String CONTENT_TYPE_HEADER = "Content-Type";
    // versions the signature scheme, and derives its key so that the application key is not used directly
    private static final String SIGNATURE_MARKER = "v2:";

    private final MessageSerializer inner;
    private final List<String> signingKeys;
    private final String algorithm;
    private final boolean acceptUnverified;
    private final ObjectMapper json = new ObjectMapper();

    public SigningSerializer(MessageSerializer inner, String signingKey) {
        this(inner, List.of(signingKey), "sha256", false);
    }

    /**
     * @param signingKeys      several keys allow to rotate them: the first one signs, all of them verify
     * @param algorithm        the hashing algorithm of the HMAC: sha256, sha384 or sha512
     * @param acceptUnverified whether to accept the messages signed as unverified, as the serializer of a failure transport does
     */
    public SigningSerializer(MessageSerializer inner, List<String> signingKeys, String algorithm, boolean acceptUnverified) {
        if (signingKeys.isEmpty() || signingKeys.stream().anyMatch(String::isEmpty)) {
            throw new InvalidArgumentException("A non-empty signing key is required.");
        }
        this.inner = inner;
        this.signingKeys = List.copyOf(signingKeys);
        this.algorithm = algorithm;
        this.acceptUnverified = acceptUnverified;
        // fail now rather than with the first message
        hmac(this.signingKeys.get(0), "");
    }

    @Override
    public EncodedEnvelope encode(Envelope envelope) {
        EncodedEnvelope encoded = inner.encode(envelope);
        boolean trusted = TrustStamp.isEnvelopeTrusted(envelope);
        if (envelope.getMessage() instanceof MessageDecodingFailedException failure) {
            // the inner serializer can send the failed envelope again as it is: it must have been signed with one of the keys, and not as unverified
            encoded = withoutSignature(encoded);
            trusted = trusted && hasValidSignature(failure.getEncodedEnvelope()) && failure.getEncodedEnvelope().header(UNVERIFIED_HEADER) == null;
            // a message refused for its signature stays refused: signing its failure, even as unverified, would let a failure transport accept it
            if (failure.getCause() instanceof InvalidMessageSignatureException) {
                return encoded;
            }
        }
        encoded = encoded.withoutHeaders(UNVERIFIED_HEADER, SIGNED_HEADERS);
        if (!trusted) {
            encoded = encoded.withHeader(UNVERIFIED_HEADER, "unverified");
        }
        List<String> names = encoded.headers().keySet().stream().filter(name -> !CONTENT_TYPE_HEADER.equals(name) && !describesTheMessage(name)).toList();
        if (!names.isEmpty()) {
            encoded = encoded.withHeader(SIGNED_HEADERS, json.valueToTree(names).toString());
        }

        return encoded.withHeader(SIGNATURE_HEADER, sign(signingKeys.get(0), getSignedPayload(encoded))).withHeader(ALGORITHM_HEADER, algorithm);
    }

    @Override
    public Envelope decode(EncodedEnvelope encodedEnvelope) {
        if (!hasValidSignature(encodedEnvelope)) {
            // nothing that the signature does not cover is read: neither the type of the message nor its stamps
            return refuse(encodedEnvelope, describeInvalidSignature(encodedEnvelope));
        }

        // the inner serializer only gets the signed headers, and so does a decode failure, as a failure transport signs it again
        Set<String> kept = new HashSet<>(getSignedHeaders(encodedEnvelope).keySet());
        kept.addAll(List.of(SIGNATURE_HEADER, ALGORITHM_HEADER, CONTENT_TYPE_HEADER));
        Map<String, String> headers = new LinkedHashMap<>(encodedEnvelope.headers());
        headers.keySet().retainAll(kept);
        encodedEnvelope = encodedEnvelope.withHeaders(headers);
        EncodedEnvelope signedEnvelope = withoutSignature(encodedEnvelope);

        if (headers.containsKey(UNVERIFIED_HEADER)) {
            if (!acceptUnverified) {
                return refuse(encodedEnvelope, "The message is signed as unverified: only a failure transport accepts it.");
            }
            Envelope envelope = inner.decode(signedEnvelope);
            if (envelope.getMessage() instanceof MessageDecodingFailedException) {
                // a claim reference it carries is verified only once retrieved: the stamps of this failure must not reach the signed message it resolves to
                envelope = envelope.with(new UnverifiedDecodingFailureStamp(envelope.allStamps()));
            }

            return envelope.with(TrustStamp.untrusted());
        }

        Envelope envelope;
        try {
            envelope = inner.decode(signedEnvelope);
        } catch (RuntimeException e) {
            // the stamps that count the retries are lost when the inner serializer throws, so the failure should not be retried
            return MessageDecodingFailedException.wrap(encodedEnvelope, e.getMessage(), new UnrecoverableMessageHandlingException(e.getMessage(), e)).with(TrustStamp.trusted());
        }
        if (envelope.getMessage() instanceof MessageDecodingFailedException failure && !hasValidSignature(failure.getEncodedEnvelope())) {
            // the failed envelope is decoded again later, so it must keep its signature
            envelope = MessageDecodingFailedException.wrap(encodedEnvelope, failure.getMessage(), failure.getCause()).with(envelope.allStamps());
        }

        return envelope.with(TrustStamp.trusted());
    }

    private static Envelope refuse(EncodedEnvelope encodedEnvelope, String error) {
        return MessageDecodingFailedException.wrap(encodedEnvelope, error, new InvalidMessageSignatureException(error));
    }

    private String describeInvalidSignature(EncodedEnvelope encodedEnvelope) {
        if (encodedEnvelope.header(SIGNATURE_HEADER) == null) {
            return "The message requires a signature but none was found.";
        }
        String given = encodedEnvelope.header(ALGORITHM_HEADER);

        return given == null || given.equals(algorithm) ? "Invalid message signature." : "Expected \"%s\" signature algorithm, \"%s\" given.".formatted(algorithm, given);
    }

    private static EncodedEnvelope withoutSignature(EncodedEnvelope encodedEnvelope) {
        return encodedEnvelope.withoutHeaders(SIGNATURE_HEADER, ALGORITHM_HEADER, UNVERIFIED_HEADER, SIGNED_HEADERS);
    }

    private boolean hasValidSignature(EncodedEnvelope encodedEnvelope) {
        String signature = encodedEnvelope.header(SIGNATURE_HEADER);
        String payload = signature == null ? null : getSignedPayload(encodedEnvelope);

        return payload != null && signingKeys.stream().anyMatch(key -> Hashing.equalsConstantTime(sign(key, payload), signature));
    }

    private String sign(String key, String payload) {
        return SIGNATURE_MARKER + hmac(hmac(key, SIGNATURE_MARKER), payload);
    }

    private String hmac(String key, String data) {
        try {
            String name = "Hmac" + algorithm.toUpperCase(Locale.ROOT).replace("-", "");
            Mac mac = Mac.getInstance(name);
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), name));

            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new InvalidArgumentException("The signature algorithm \"%s\" is not supported.".formatted(algorithm), e);
        }
    }

    /** Returns the body and the signed headers as the payload the signature covers, or null when a signed header is missing. */
    private String getSignedPayload(EncodedEnvelope encodedEnvelope) {
        Map<String, String> headers = getSignedHeaders(encodedEnvelope);
        if (headers == null) {
            return null;
        }
        // the lengths make the encoding unambiguous, and the headers are sorted since transports are free to reorder them
        StringBuilder payload = new StringBuilder();
        append(payload, encodedEnvelope.body());
        headers.forEach((name, value) -> {
            append(payload, name);
            append(payload, value);
        });

        return payload.toString();
    }

    private static void append(StringBuilder payload, String value) {
        payload.append(value.length()).append(':').append(value);
    }

    /**
     * Returns the headers that the signature covers, sorted by name, or null when a listed header is missing.
     *
     * <p>The list itself is signed, so that a signature with a list never matches a signature without a list.
     */
    private Map<String, String> getSignedHeaders(EncodedEnvelope encodedEnvelope) {
        Map<String, String> headers = encodedEnvelope.headers();
        TreeMap<String, String> signed = new TreeMap<>();
        headers.forEach((name, value) -> {
            if (value != null && describesTheMessage(name)) {
                signed.put(name, value);
            }
        });
        String list = headers.get(SIGNED_HEADERS);
        if (list == null) {
            return signed;
        }
        JsonNode names;
        try {
            names = json.readTree(list);
        } catch (JsonProcessingException e) {
            return null;
        }
        if (!names.isArray()) {
            return null;
        }
        signed.put(SIGNED_HEADERS, list);
        for (JsonNode name : names) {
            if (!name.isTextual() || headers.get(name.textValue()) == null) {
                return null;
            }
            signed.put(name.textValue(), headers.get(name.textValue()));
        }

        return signed;
    }

    private static boolean describesTheMessage(String name) {
        return JacksonMessageSerializer.TYPE_HEADER.equals(name) || UNVERIFIED_HEADER.equals(name) || name.startsWith(JacksonMessageSerializer.STAMP_HEADER_PREFIX);
    }
}
