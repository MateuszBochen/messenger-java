/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Configures the transports and the serialized type name of a message class. Subclasses and implementations inherit it. */
@Documented
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface AsMessage {

    /** Names of the transports to which the message should be routed, unless the routing configuration names others. */
    String[] transport() default {};

    /** The serialized type to use when sending or receiving the message, the class name when empty. */
    String serializedTypeName() default "";

    /** Alternate serialized type names that also decode to this message. */
    String[] serializedTypeNameAliases() default {};
}
