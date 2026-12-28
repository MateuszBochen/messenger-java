/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger;

import static org.junit.jupiter.api.Assertions.*;

import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import io.github.mateuszbochen.messenger.fixtures.DummyMessage;
import io.github.mateuszbochen.messenger.stamp.BusNameStamp;
import io.github.mateuszbochen.messenger.stamp.DelayStamp;
import io.github.mateuszbochen.messenger.stamp.HandledStamp;
import io.github.mateuszbochen.messenger.stamp.NonSendableStamp;
import io.github.mateuszbochen.messenger.stamp.ReceivedStamp;
import org.junit.jupiter.api.Test;

import java.util.List;

class EnvelopeTest {

    @Test
    void isImmutable() {
        Envelope envelope = new Envelope(new DummyMessage("a"), new DelayStamp(1));
        Envelope changed = envelope.with(new DelayStamp(2), new BusNameStamp("bus"));

        assertEquals(List.of(new DelayStamp(1)), envelope.all(DelayStamp.class));
        assertEquals(List.of(new DelayStamp(1), new DelayStamp(2)), changed.all(DelayStamp.class));
        assertEquals(new DelayStamp(2), changed.last(DelayStamp.class));
        assertNull(envelope.last(BusNameStamp.class));
        assertThrows(UnsupportedOperationException.class, () -> changed.all(DelayStamp.class).clear());
    }

    @Test
    void removesStamps() {
        Envelope envelope = new Envelope(new DummyMessage("a"), new DelayStamp(1), new ReceivedStamp("x"), new BusNameStamp("bus"));

        assertFalse(envelope.withoutAll(DelayStamp.class).has(DelayStamp.class));
        assertEquals(List.of(new DelayStamp(1), new BusNameStamp("bus")), envelope.withoutStampsOfType(NonSendableStamp.class).allStamps());
        assertSame(envelope, envelope.withoutAll(HandledStamp.class));
    }

    @Test
    void doesNotNestEnvelopes() {
        Envelope envelope = new Envelope(new DummyMessage("a"));

        assertSame(envelope, Envelope.wrap(envelope));
        assertThrows(InvalidArgumentException.class, () -> new Envelope(envelope));
    }
}
