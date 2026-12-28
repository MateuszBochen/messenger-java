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

/**
 * Selects the Jackson view ({@code @JsonView}) used to encode and decode the message.
 *
 * @param view the class name of the view
 */
public record SerializerStamp(String view) implements Stamp {

    public static SerializerStamp of(Class<?> view) {
        return new SerializerStamp(view.getName());
    }
}
