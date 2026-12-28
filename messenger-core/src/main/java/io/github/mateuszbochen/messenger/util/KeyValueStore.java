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

/** Stores strings by key. Workers read restart signals from it, and {@code ClaimCheckSerializer} stores large messages in it. */
public interface KeyValueStore {

    /** Returns the value, or null when there is none. */
    String get(String key);

    void put(String key, String value);

    void delete(String key);
}
