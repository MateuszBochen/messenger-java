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

import io.github.mateuszbochen.messenger.exception.LogicException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** @hidden internal: orders handlers and middleware by their "before" and "after" constraints */
public final class ConstraintSorter {

    /** @param names all the names other items can use to refer to this one */
    public record Item<T>(T value, Set<String> names, List<String> before, List<String> after) {
    }

    private ConstraintSorter() {
    }

    /** Keeps the given order, except where a constraint requires another one. Constraints on unknown names are ignored. */
    public static <T> List<T> sort(List<Item<T>> items) {
        int size = items.size();
        List<Set<Integer>> predecessors = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            predecessors.add(new HashSet<>());
        }
        for (int i = 0; i < size; i++) {
            for (int j = 0; j < size; j++) {
                if (i == j) {
                    continue;
                }
                if (items.get(i).before().stream().anyMatch(items.get(j).names()::contains)) {
                    predecessors.get(j).add(i);
                }
                if (items.get(i).after().stream().anyMatch(items.get(j).names()::contains)) {
                    predecessors.get(i).add(j);
                }
            }
        }

        List<T> sorted = new ArrayList<>();
        Set<Integer> done = new LinkedHashSet<>();
        while (done.size() < size) {
            int next = -1;
            for (int i = 0; i < size && next < 0; i++) {
                if (!done.contains(i) && done.containsAll(predecessors.get(i))) {
                    next = i;
                }
            }
            if (next < 0) {
                throw new LogicException("Circular \"before\"/\"after\" constraints between: %s.".formatted(
                    items.stream().filter(item -> !done.contains(items.indexOf(item))).map(item -> item.names().iterator().next()).collect(Collectors.joining(", "))));
            }
            done.add(next);
            sorted.add(items.get(next).value());
        }

        return sorted;
    }
}
