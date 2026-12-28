/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.stamp;

import java.util.Arrays;
import java.util.List;

/**
 * Selects the validation groups of a message.
 *
 * @param groups the class names of the groups
 */
public record ValidationStamp(List<String> groups) implements Stamp {

    public static ValidationStamp of(Class<?>... groups) {
        return new ValidationStamp(Arrays.stream(groups).map(Class::getName).toList());
    }
}
