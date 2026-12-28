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

import io.github.mateuszbochen.messenger.middleware.Middleware;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Adds a middleware to a message bus.
 *
 * <p>Without {@link #before()} or {@link #after()}, the middleware runs after the ones listed in the configuration of the bus.
 */
@Documented
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface AsMessageMiddleware {

    /** The name of the bus to add the middleware to, or "*" for all buses. */
    String bus() default "*";

    /** Middleware classes of the same bus this one runs before. */
    Class<? extends Middleware>[] before() default {};

    /** Middleware classes of the same bus this one runs after. */
    Class<? extends Middleware>[] after() default {};
}
