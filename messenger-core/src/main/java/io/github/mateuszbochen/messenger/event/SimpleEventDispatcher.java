/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.event;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** Calls the listeners in the thread that dispatches the event. A listener that throws stops the dispatch. */
public final class SimpleEventDispatcher implements EventDispatcher, ListenerRegistry {

    private record Listener(Class<?> eventType, int priority, Consumer<Object> callback) {
    }

    private final EventDispatcher parent;
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();

    public SimpleEventDispatcher() {
        this(null);
    }

    private SimpleEventDispatcher(EventDispatcher parent) {
        this.parent = parent;
    }

    /**
     * Returns a dispatcher with the listeners of the given one, to which more can be added without changing the original.
     *
     * <p>The listeners of both are called in the order of their priorities when the given dispatcher is a {@code SimpleEventDispatcher}.
     * The ones of another dispatcher are called last.
     */
    public static SimpleEventDispatcher scopedFrom(EventDispatcher parent) {
        return new SimpleEventDispatcher(parent);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <E> void addListener(Class<E> eventType, int priority, Consumer<? super E> listener) {
        listeners.add(new Listener(eventType, priority, (Consumer<Object>) (Consumer<?>) listener));
    }

    @Override
    public <E> E dispatch(E event) {
        List<Listener> called = new ArrayList<>();
        EventDispatcher foreignParent = collect(event, called);
        called.sort(Comparator.comparingInt(Listener::priority).reversed());
        called.forEach(listener -> listener.callback().accept(event));

        return foreignParent == null ? event : foreignParent.dispatch(event);
    }

    private EventDispatcher collect(Object event, List<Listener> target) {
        EventDispatcher foreignParent = parent instanceof SimpleEventDispatcher simple ? simple.collect(event, target) : parent;
        listeners.stream().filter(listener -> listener.eventType().isInstance(event)).forEach(target::add);

        return foreignParent;
    }
}
