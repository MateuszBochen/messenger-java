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

import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import io.github.mateuszbochen.messenger.stamp.Stamp;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A message wrapped in an envelope with stamps (configurations, markers, ...).
 *
 * <p>Envelopes are immutable: every method that changes the stamps returns a new instance.
 */
public final class Envelope {

    private final Object message;
    private final Map<Class<? extends Stamp>, List<Stamp>> stamps;

    public Envelope(Object message, Stamp... stamps) {
        this(message, Arrays.asList(stamps));
    }

    public Envelope(Object message, Collection<? extends Stamp> stamps) {
        this(message, add(new LinkedHashMap<>(), stamps));
        if (message instanceof Envelope) {
            throw new InvalidArgumentException("An envelope cannot hold another envelope, use Envelope.wrap() instead.");
        }
    }

    private Envelope(Object message, Map<Class<? extends Stamp>, List<Stamp>> stamps) {
        this.message = Objects.requireNonNull(message, "message");
        this.stamps = stamps;
    }

    /** Makes sure the message is in an Envelope and adds the given stamps. */
    public static Envelope wrap(Object message, Stamp... stamps) {
        return wrap(message, Arrays.asList(stamps));
    }

    /** Makes sure the message is in an Envelope and adds the given stamps. */
    public static Envelope wrap(Object message, Collection<? extends Stamp> stamps) {
        return message instanceof Envelope envelope ? envelope.with(stamps) : new Envelope(message, stamps);
    }

    /** Adds one or more stamps. */
    public Envelope with(Stamp... stamps) {
        return with(Arrays.asList(stamps));
    }

    /** Adds the given stamps. */
    public Envelope with(Collection<? extends Stamp> stamps) {
        return stamps.isEmpty() ? this : new Envelope(message, add(new LinkedHashMap<>(this.stamps), stamps));
    }

    /** Removes all stamps of the given class, subclasses excluded. */
    public Envelope withoutAll(Class<? extends Stamp> stampClass) {
        if (!stamps.containsKey(stampClass)) {
            return this;
        }
        Map<Class<? extends Stamp>, List<Stamp>> remaining = new LinkedHashMap<>(stamps);
        remaining.remove(stampClass);

        return new Envelope(message, remaining);
    }

    /** Removes all stamps that extend or implement the given type. */
    public Envelope withoutStampsOfType(Class<?> type) {
        Map<Class<? extends Stamp>, List<Stamp>> remaining = new LinkedHashMap<>(stamps);
        remaining.keySet().removeIf(type::isAssignableFrom);

        return remaining.size() == stamps.size() ? this : new Envelope(message, remaining);
    }

    /** Returns the last stamp of exactly the given class, or null when there is none. */
    public <S extends Stamp> S last(Class<S> stampClass) {
        List<Stamp> list = stamps.get(stampClass);

        return list == null ? null : stampClass.cast(list.get(list.size() - 1));
    }

    /** Tells whether the envelope has a stamp of exactly the given class. */
    public boolean has(Class<? extends Stamp> stampClass) {
        return stamps.containsKey(stampClass);
    }

    /** Returns the stamps of exactly the given class, in the order they were added. */
    @SuppressWarnings("unchecked")
    public <S extends Stamp> List<S> all(Class<S> stampClass) {
        return (List<S>) stamps.getOrDefault(stampClass, List.of());
    }

    /** Returns all stamps by class. */
    public Map<Class<? extends Stamp>, List<Stamp>> all() {
        return Collections.unmodifiableMap(stamps);
    }

    /** Returns all stamps in a flat list, grouped by class. */
    public List<Stamp> allStamps() {
        return stamps.values().stream().flatMap(List::stream).toList();
    }

    public Object getMessage() {
        return message;
    }

    @Override
    public String toString() {
        return "Envelope[message=" + message.getClass().getName() + ", stamps=" + stamps.keySet().stream().map(Class::getSimpleName).toList() + "]";
    }

    private static Map<Class<? extends Stamp>, List<Stamp>> add(Map<Class<? extends Stamp>, List<Stamp>> target, Collection<? extends Stamp> stamps) {
        for (Stamp stamp : stamps) {
            // the lists are shared between envelopes, so they are replaced instead of being changed
            target.merge(stamp.getClass(), List.of(stamp), (previous, added) -> {
                List<Stamp> merged = new ArrayList<>(previous);
                merged.addAll(added);

                return Collections.unmodifiableList(merged);
            });
        }

        return target;
    }
}
