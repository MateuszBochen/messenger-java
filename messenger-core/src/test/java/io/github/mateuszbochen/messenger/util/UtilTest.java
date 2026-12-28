/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.util;

import static org.junit.jupiter.api.Assertions.*;

import io.github.mateuszbochen.messenger.event.SimpleEventDispatcher;
import io.github.mateuszbochen.messenger.exception.LogicException;
import io.github.mateuszbochen.messenger.fixtures.MutableClock;
import io.github.mateuszbochen.messenger.lock.InMemoryLockStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

class UtilTest {

    @Test
    void sortsByConstraintsAndKeepsTheOrderOtherwise() {
        assertEquals(List.of("a", "b", "c"), sort(item("a"), item("b"), item("c")));
        assertEquals(List.of("b", "c", "a"), sort(item("a", List.of(), List.of("c")), item("b"), item("c")));
        assertEquals(List.of("a", "c", "b"), sort(item("a"), item("b"), item("c", List.of("b"), List.of("unknown"))));
        assertThrows(LogicException.class, () -> sort(item("a", List.of("b"), List.of()), item("b", List.of("a"), List.of())));
    }

    @Test
    void storesValuesInFiles(@TempDir Path directory) {
        FileKeyValueStore store = new FileKeyValueStore(directory.resolve("sub"));

        assertNull(store.get("../key"));
        store.put("../key", "1");
        store.put("../key", "2");
        assertEquals("2", store.get("../key"));
        store.delete("../key");
        assertNull(store.get("../key"));
    }

    @Test
    void locksUntilReleasedOrExpired() {
        MutableClock clock = new MutableClock();
        InMemoryLockStore locks = new InMemoryLockStore(clock);

        assertTrue(locks.acquire("k", "a", Duration.ofSeconds(5)));
        assertFalse(locks.acquire("k", "b", null));
        locks.release("k", "b");
        assertFalse(locks.acquire("k", "b", null));
        clock.advance(Duration.ofSeconds(5));
        assertTrue(locks.acquire("k", "b", null));
        locks.release("k", "b");
        assertTrue(locks.acquire("k", "c", null));
    }

    @Test
    void ordersListenersAcrossScopes() {
        List<String> calls = new ArrayList<>();
        SimpleEventDispatcher parent = new SimpleEventDispatcher();
        parent.addListener(String.class, -10, event -> calls.add("late"));
        parent.addListener(Object.class, 10, event -> calls.add("early"));
        SimpleEventDispatcher scoped = SimpleEventDispatcher.scopedFrom(parent);
        scoped.addListener(String.class, event -> calls.add("scoped"));

        scoped.dispatch("event");
        assertEquals(List.of("early", "scoped", "late"), calls);
        parent.dispatch("event");
        assertEquals(5, calls.size());
    }

    private static ConstraintSorter.Item<String> item(String name) {
        return item(name, List.of(), List.of());
    }

    private static ConstraintSorter.Item<String> item(String name, List<String> before, List<String> after) {
        return new ConstraintSorter.Item<>(name, Set.of(name), before, after);
    }

    @SafeVarargs
    @SuppressWarnings("varargs")
    private static List<String> sort(ConstraintSorter.Item<String>... items) {
        return ConstraintSorter.sort(List.of(items));
    }
}
