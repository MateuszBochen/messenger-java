/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.message;

import io.github.mateuszbochen.messenger.stamp.Stamp;

import java.util.Collection;

/** Implemented by the messages that bring their own stamps. */
public interface DefaultStampsProvider {

    /** The stamps which are added to the envelope, unless it has a stamp of the same class already. */
    Collection<? extends Stamp> getDefaultStamps();
}
