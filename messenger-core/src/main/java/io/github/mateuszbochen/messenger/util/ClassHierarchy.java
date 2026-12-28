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

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** @hidden internal helpers */
public final class ClassHierarchy {

    private static final ClassValue<List<Class<?>>> CACHE = new ClassValue<>() {
        @Override
        protected List<Class<?>> computeValue(Class<?> type) {
            Set<Class<?>> types = new LinkedHashSet<>();
            for (Class<?> c = type; c != null; c = c.getSuperclass()) {
                types.add(c);
            }
            for (Class<?> c = type; c != null; c = c.getSuperclass()) {
                addInterfaces(c, types);
            }

            return List.copyOf(types);
        }
    };

    private ClassHierarchy() {
    }

    /** Returns the class, then its parents, then the interfaces they implement. */
    public static List<Class<?>> of(Class<?> type) {
        return CACHE.get(type);
    }

    /** Returns the type names a message class can be registered under: its hierarchy, the wildcards of its package, and "*". */
    public static List<String> typeNames(Class<?> type) {
        List<String> names = new ArrayList<>(of(type).stream().map(Class::getName).toList());
        String name = type.getName();
        for (int dot = name.lastIndexOf('.'); dot > 0; dot = name.lastIndexOf('.', dot - 1)) {
            names.add(name.substring(0, dot) + ".*");
        }
        names.add("*");

        return names;
    }

    /** Returns the class bound to a type parameter of a generic parent of the given class, or null when it is not a class. */
    public static Class<?> resolveTypeArgument(Class<?> type, Class<?> genericParent, int index) {
        return rawClass(resolve(type, genericParent, index, new HashMap<>()));
    }

    private static Type resolve(Type type, Class<?> target, int index, Map<TypeVariable<?>, Type> bindings) {
        Class<?> raw;
        if (type instanceof ParameterizedType parameterized) {
            raw = (Class<?>) parameterized.getRawType();
            TypeVariable<?>[] variables = raw.getTypeParameters();
            for (int i = 0; i < variables.length; i++) {
                Type argument = parameterized.getActualTypeArguments()[i];
                bindings.put(variables[i], argument instanceof TypeVariable<?> variable ? bindings.getOrDefault(variable, variable) : argument);
            }
        } else if (type instanceof Class<?> c) {
            raw = c;
        } else {
            return null;
        }
        if (raw == target) {
            return bindings.get(target.getTypeParameters()[index]);
        }
        if (!target.isAssignableFrom(raw)) {
            return null;
        }
        for (Type parent : raw.getGenericInterfaces()) {
            Type found = resolve(parent, target, index, bindings);
            if (found != null) {
                return found;
            }
        }

        return raw.getGenericSuperclass() == null ? null : resolve(raw.getGenericSuperclass(), target, index, bindings);
    }

    private static Class<?> rawClass(Type type) {
        if (type instanceof Class<?> c) {
            return c;
        }

        return type instanceof ParameterizedType parameterized ? (Class<?>) parameterized.getRawType() : null;
    }

    private static void addInterfaces(Class<?> type, Set<Class<?>> types) {
        for (Class<?> parent : type.getInterfaces()) {
            if (types.add(parent)) {
                addInterfaces(parent, types);
            }
        }
    }
}
