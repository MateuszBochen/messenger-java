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

import static org.junit.jupiter.api.Assertions.*;

import io.github.mateuszbochen.messenger.Envelope;
import io.github.mateuszbochen.messenger.annotation.AsMessage;
import io.github.mateuszbochen.messenger.exception.ClaimCheckNotFoundException;
import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import io.github.mateuszbochen.messenger.exception.InvalidMessageSignatureException;
import io.github.mateuszbochen.messenger.exception.MessageDecodingFailedException;
import io.github.mateuszbochen.messenger.fixtures.DummyMessage;
import io.github.mateuszbochen.messenger.fixtures.FailureNotice;
import io.github.mateuszbochen.messenger.fixtures.SecondMessage;
import io.github.mateuszbochen.messenger.fixtures.TestApp;
import io.github.mateuszbochen.messenger.stamp.BusNameStamp;
import io.github.mateuszbochen.messenger.stamp.CausationStamp;
import io.github.mateuszbochen.messenger.stamp.ChainStamp;
import io.github.mateuszbochen.messenger.stamp.CorrelationStamp;
import io.github.mateuszbochen.messenger.stamp.DeduplicateStamp;
import io.github.mateuszbochen.messenger.stamp.DelayStamp;
import io.github.mateuszbochen.messenger.stamp.DispatchOnFailureStamp;
import io.github.mateuszbochen.messenger.stamp.ErrorDetailsStamp;
import io.github.mateuszbochen.messenger.stamp.FailedMessageStamp;
import io.github.mateuszbochen.messenger.stamp.HandledStamp;
import io.github.mateuszbochen.messenger.stamp.MessageIdStamp;
import io.github.mateuszbochen.messenger.stamp.NonSendableStamp;
import io.github.mateuszbochen.messenger.stamp.OutboxStamp;
import io.github.mateuszbochen.messenger.stamp.ReceivedStamp;
import io.github.mateuszbochen.messenger.stamp.RedeliveryStamp;
import io.github.mateuszbochen.messenger.stamp.SentToFailureTransportStamp;
import io.github.mateuszbochen.messenger.stamp.SerializerStamp;
import io.github.mateuszbochen.messenger.stamp.Stamp;
import io.github.mateuszbochen.messenger.stamp.TransportMessageIdStamp;
import io.github.mateuszbochen.messenger.stamp.TransportNamesStamp;
import io.github.mateuszbochen.messenger.stamp.TrustStamp;
import io.github.mateuszbochen.messenger.stamp.ValidationStamp;
import io.github.mateuszbochen.messenger.util.InMemoryKeyValueStore;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

class SerializersTest {

    @AsMessage(serializedTypeName = "order.placed", serializedTypeNameAliases = "order.created")
    record OrderPlaced(String id, Optional<Integer> quantity, LocalDate day) {
    }

    static class PlainMessage {
        private String name;
        private transient String secret = "s";

        PlainMessage() {
        }

        PlainMessage(String name) {
            this.name = name;
        }

        public String getComputed() {
            throw new IllegalStateException("getters are not used");
        }
    }

    record ObjectStamp(String name, List<Integer> numbers) implements Stamp {
    }

    private final JacksonMessageSerializer serializer = TestApp.serializer();

    @Test
    void encodesAndDecodesMessages() {
        SecondMessage message = new SecondMessage(3, Instant.parse("2026-05-01T10:00:00.123456Z"));

        EncodedEnvelope encoded = serializer.encode(new Envelope(message));

        assertEquals("{\"number\":3,\"at\":\"2026-05-01T10:00:00.123456Z\"}", encoded.body());
        assertEquals(SecondMessage.class.getName(), encoded.header("type"));
        assertEquals(message, serializer.decode(encoded).getMessage());
        assertEquals("plain", ((PlainMessage) serializer.decode(serializer.encode(new Envelope(new PlainMessage("plain")))).getMessage()).name);
    }

    @Test
    void encodesAndDecodesEveryStamp() {
        List<Stamp> stamps = List.of(
            new BusNameStamp("bus"), new CausationStamp("c"), new CorrelationStamp("co"), DeduplicateStamp.of("key").withToken("token"), new DelayStamp(10),
            ErrorDetailsStamp.create(new IllegalStateException("outer", new IOException("inner"))), new HandledStamp(null, "handler"), new MessageIdStamp("m"),
            new OutboxStamp("target", Map.of("a", "b")), new RedeliveryStamp(2, Instant.parse("2026-01-01T00:00:00Z")), new SentToFailureTransportStamp("async"),
            SerializerStamp.of(Object.class), new TransportMessageIdStamp(5), TransportNamesStamp.of("a", "b"), ValidationStamp.of(Object.class),
            new ObjectStamp("name", List.of(1, 2)));

        Envelope decoded = serializer.decode(serializer.encode(new Envelope(new DummyMessage("x"), stamps)));

        assertEquals(new DummyMessage("x"), decoded.getMessage());
        assertEquals(new HashSet<>(stamps), new HashSet<>(decoded.withoutStampsOfType(NonSendableStamp.class).allStamps()));
    }

    @Test
    void doesNotEncodeResultsNorNonSendableStamps() {
        EncodedEnvelope encoded = serializer.encode(new Envelope(new DummyMessage("x"), new HandledStamp(new Object(), "h"), new ReceivedStamp("async"), TrustStamp.trusted()));

        assertEquals(new HandledStamp(null, "h"), serializer.decode(encoded).last(HandledStamp.class));
        assertEquals(1, encoded.headers().keySet().stream().filter(name -> name.startsWith("X-Message-Stamp-")).count());
        // a forged header is ignored
        Envelope forged = serializer.decode(encoded.withHeader("X-Message-Stamp-" + ReceivedStamp.class.getName(), "[{\"transportName\":\"x\"}]"));
        assertFalse(forged.has(ReceivedStamp.class));
        assertEquals(new DummyMessage("x"), forged.getMessage());
    }

    @Test
    void encodesTheMessagesHeldByStamps() {
        Envelope chained = new Envelope(new DummyMessage("next"), new DelayStamp(7));
        MessageDecodingFailedException failure = new MessageDecodingFailedException("broken", null, new EncodedEnvelope("{", Map.of("type", "x")));

        Envelope decoded = serializer.decode(serializer.encode(new Envelope(new DummyMessage("x"),
            new ChainStamp(chained, new FailureNotice("last")), new DispatchOnFailureStamp(new FailureNotice("failed")), new FailedMessageStamp(failure))));

        List<Object> messages = decoded.last(ChainStamp.class).messages();
        assertEquals(new DelayStamp(7), ((Envelope) messages.get(0)).last(DelayStamp.class));
        assertEquals(new DummyMessage("next"), ((Envelope) messages.get(0)).getMessage());
        assertEquals(new FailureNotice("last"), messages.get(1));
        assertEquals(new FailureNotice("failed"), decoded.last(DispatchOnFailureStamp.class).message());
        assertEquals("{", ((MessageDecodingFailedException) decoded.last(FailedMessageStamp.class).message()).getEncodedEnvelope().body());
    }

    @Test
    void usesTypeNames() {
        JacksonMessageSerializer registered = new JacksonMessageSerializer(MessageTypes.builder().register(OrderPlaced.class).map("old", DummyMessage.class).map("new", DummyMessage.class).build());
        OrderPlaced message = new OrderPlaced("1", Optional.of(2), LocalDate.of(2026, 1, 2));
        EncodedEnvelope encoded = registered.encode(new Envelope(message));

        assertEquals("order.placed", encoded.header("type"));
        assertEquals(message, registered.decode(encoded).getMessage());
        assertEquals(message, registered.decode(encoded.withHeader("type", "order.created")).getMessage());
        assertEquals("new", registered.encode(new Envelope(new DummyMessage("x"))).header("type"));
        assertEquals(new DummyMessage("x"), registered.decode(new EncodedEnvelope("{\"message\":\"x\"}", Map.of("type", "old"))).getMessage());
    }

    @Test
    void refusesTypesThatAreNotAllowed() {
        JacksonMessageSerializer strict = new JacksonMessageSerializer(MessageTypes.builder().build());

        for (String type : List.of(DummyMessage.class.getName(), "java.util.HashMap", "javax.swing.JEditorPane", "missing.Type")) {
            Envelope envelope = strict.decode(new EncodedEnvelope("{\"message\":\"x\"}", Map.of("type", type)));
            assertInstanceOf(MessageDecodingFailedException.class, envelope.getMessage(), type);
        }
    }

    @Test
    void keepsTheStampsAndTheContentOfADecodingFailure() {
        EncodedEnvelope encoded = serializer.encode(new Envelope(new DummyMessage("x"), new RedeliveryStamp(2))).withBody("{broken");

        Envelope envelope = serializer.decode(encoded);

        assertInstanceOf(MessageDecodingFailedException.class, envelope.getMessage());
        assertEquals(2, RedeliveryStamp.getRetryCountFromEnvelope(envelope));
        EncodedEnvelope again = serializer.encode(envelope.with(new DelayStamp(1)));
        assertEquals("{broken", again.body());
        assertEquals(DummyMessage.class.getName(), again.header("type"));
        assertEquals(new DelayStamp(1), serializer.decode(again).last(DelayStamp.class));
    }

    @Test
    void failsOnUnknownOrInvalidStamps() {
        EncodedEnvelope encoded = serializer.encode(new Envelope(new DummyMessage("x"), new RedeliveryStamp(1)));

        for (Map.Entry<String, String> header : Map.of("missing.Stamp", "[{}]", "java.lang.String", "[\"x\"]", BusNameStamp.class.getName(), "nope").entrySet()) {
            Envelope envelope = serializer.decode(encoded.withHeader("X-Message-Stamp-" + header.getKey(), header.getValue()));
            assertInstanceOf(MessageDecodingFailedException.class, envelope.getMessage());
            assertEquals(1, RedeliveryStamp.getRetryCountFromEnvelope(envelope));
        }
    }

    @Test
    void reusesTheBodyOfTheSameMessageOnly() {
        EncodedEnvelope encoded = serializer.encode(new Envelope(new DummyMessage("x"))).withBody("{ \"message\" : \"x\" }");
        Envelope decoded = serializer.decode(encoded);

        assertEquals("{ \"message\" : \"x\" }", serializer.encode(decoded).body());
        assertEquals("{\"message\":\"y\"}", serializer.encode(new Envelope(new DummyMessage("y"), decoded.allStamps())).body());
        assertEquals("{\"message\":\"x\"}", TestApp.serializer().encode(decoded).body());
    }

    @Test
    void signsMessages() {
        SigningSerializer signing = new SigningSerializer(serializer, "secret");
        EncodedEnvelope encoded = signing.encode(new Envelope(new DummyMessage("x"), new BusNameStamp("bus")));

        Envelope decoded = signing.decode(encoded.withHeader("X-Added-By-Broker", "1"));
        assertEquals(new DummyMessage("x"), decoded.getMessage());
        assertTrue(TrustStamp.isExplicitlyTrusted(decoded));

        String busHeader = "X-Message-Stamp-" + BusNameStamp.class.getName();
        for (EncodedEnvelope tampered : List.of(
            encoded.withBody("{\"message\":\"y\"}"), encoded.withHeader("type", FailureNotice.class.getName()), encoded.withHeader(busHeader, "[{\"busName\":\"other\"}]"),
            encoded.withoutHeaders(busHeader), encoded.withoutHeaders("Body-Sign"), encoded.withHeader("Sign-Trust", "unverified"),
            encoded.withHeader("X-Message-Stamp-" + DelayStamp.class.getName(), "[{\"delay\":1}]"))) {
            Envelope envelope = signing.decode(tampered);
            MessageDecodingFailedException failure = assertInstanceOf(MessageDecodingFailedException.class, envelope.getMessage());
            assertInstanceOf(InvalidMessageSignatureException.class, failure.getCause());
            assertFalse(TrustStamp.isExplicitlyTrusted(envelope));
        }
    }

    @Test
    void rotatesTheSigningKeys() {
        EncodedEnvelope old = new SigningSerializer(serializer, "old").encode(new Envelope(new DummyMessage("x")));

        assertEquals(new DummyMessage("x"), new SigningSerializer(serializer, List.of("new", "old"), "sha256", false).decode(old).getMessage());
        assertInstanceOf(MessageDecodingFailedException.class, new SigningSerializer(serializer, "new").decode(old).getMessage());
        assertThrows(InvalidArgumentException.class, () -> new SigningSerializer(serializer, ""));
        assertThrows(InvalidArgumentException.class, () -> new SigningSerializer(serializer, List.of("k"), "crc32", false));
    }

    @Test
    void marksTheMessagesThatNothingVerified() {
        SigningSerializer signing = new SigningSerializer(serializer, "secret");
        SigningSerializer failureTransport = new SigningSerializer(serializer, List.of("secret"), "sha256", true);
        EncodedEnvelope unverified = signing.encode(new Envelope(new DummyMessage("x"), new ReceivedStamp("unsigned")));

        assertInstanceOf(MessageDecodingFailedException.class, signing.decode(unverified).getMessage());
        Envelope accepted = failureTransport.decode(unverified);
        assertEquals(new DummyMessage("x"), accepted.getMessage());
        assertFalse(TrustStamp.isEnvelopeTrusted(accepted));
    }

    @Test
    void neverSignsTheFailureOfAForgedMessage() {
        SigningSerializer signing = new SigningSerializer(serializer, "secret");
        SigningSerializer failureTransport = new SigningSerializer(serializer, List.of("secret"), "sha256", true);
        Envelope forged = signing.decode(serializer.encode(new Envelope(new DummyMessage("forged"))));

        Envelope decoded = failureTransport.decode(failureTransport.encode(forged.with(new ReceivedStamp("async"))));

        assertInstanceOf(MessageDecodingFailedException.class, decoded.getMessage());
        assertFalse(TrustStamp.isEnvelopeTrusted(decoded.with(new ReceivedStamp("failed"))));
    }

    @Test
    void checksLargeMessagesIntoAStore() {
        InMemoryKeyValueStore store = new InMemoryKeyValueStore();
        ClaimCheckSerializer claimCheck = new ClaimCheckSerializer(new SigningSerializer(serializer, "secret"), store, 600);
        DummyMessage large = new DummyMessage("ż".repeat(1000));

        EncodedEnvelope claim = claimCheck.encode(new Envelope(large, new BusNameStamp("bus")));

        assertTrue(claim.body().length() < 200);
        assertNull(claim.header("type"));
        assertEquals(large, claimCheck.decode(claim).getMessage());
        assertEquals(new DummyMessage("s"), claimCheck.decode(claimCheck.encode(new Envelope(new DummyMessage("s")))).getMessage());

        Envelope otherBus = claimCheck.decode(claim.withHeader("X-Messenger-Claim-Check-Bus", "other"));
        assertInstanceOf(MessageDecodingFailedException.class, otherBus.getMessage());
        store.delete(claim.body().replaceAll(".*\"id\":\"(\\w+)\".*", "$1"));
        Envelope lost = claimCheck.decode(claim);
        assertInstanceOf(ClaimCheckNotFoundException.class, ((MessageDecodingFailedException) lost.getMessage()).getCause());
        assertEquals("bus", lost.last(BusNameStamp.class).busName());
        // the failure is sent again with its reference
        assertTrue(claimCheck.encode(lost.with(new RedeliveryStamp(1))).body().contains("digest"));
    }

    @Test
    void exchangesMessagesWithoutStamps() {
        InteropSerializer interop = new InteropSerializer(serializer, encoded -> encoded.body().contains("text") ? FailureNotice.class.getName() : null, List.of(new IdentityStampHeaderMapper()));
        Envelope envelope = new Envelope(new DummyMessage("x"), new BusNameStamp("bus"), new MessageIdStamp("m1"), new CorrelationStamp("c1"));

        EncodedEnvelope encoded = interop.encode(envelope);

        assertEquals(Set.of("type", "Content-Type", "message_id", "correlation_id"), encoded.headers().keySet());
        Envelope decoded = interop.decode(encoded);
        assertEquals(new MessageIdStamp("m1"), decoded.last(MessageIdStamp.class));
        assertFalse(decoded.has(BusNameStamp.class));

        assertEquals(new FailureNotice("hi"), interop.decode(new EncodedEnvelope("{\"text\":\"hi\"}", Map.of("a", "b"))).getMessage());
        assertInstanceOf(MessageDecodingFailedException.class, interop.decode(new EncodedEnvelope("{}", Map.of("a", "b"))).getMessage());

        EncodedEnvelope retry = interop.encode(decoded.with(new ReceivedStamp("in"), new RedeliveryStamp(1), new DelayStamp(3)));
        assertEquals(1, RedeliveryStamp.getRetryCountFromEnvelope(interop.decode(retry)));
        assertFalse(interop.decode(retry).has(DelayStamp.class));
        assertFalse(interop.decode(interop.encode(decoded.with(new ReceivedStamp("in"), new RedeliveryStamp(-5)))).has(RedeliveryStamp.class));
    }
}
