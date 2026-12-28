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
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Registers the class or the method as a message handler. */
@Documented
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Repeatable(AsMessageHandlers.class)
public @interface AsMessageHandler {

    /** Name of the bus from which this handler can receive messages, by default all buses. */
    String bus() default "";

    /** Name of the transport from which this handler can receive messages, by default all transports. */
    String fromTransport() default "";

    /** Type of messages that can be processed by the handler, only needed if it can't be guessed from the parameter. */
    Class<?> handles() default void.class;

    /** Name of the method that will process the message, only if the target is a class that is not a {@code MessageHandler}. */
    String method() default "";

    /** Priority of this handler when multiple handlers can process the same message, higher comes first. */
    int priority() default 0;

    /**
     * Whether the handler requires a verified signature for the messages received from a transport.
     * Such messages must come from transports that sign every message.
     */
    boolean sign() default false;

    /**
     * Name of the transport to route the handled messages to.
     * The handler then only receives messages from that transport, as with {@link #fromTransport()}.
     */
    String transport() default "";

    /** Handlers this one runs before, as class names or {@code class::method}. */
    String[] before() default {};

    /** Handlers this one runs after, as class names or {@code class::method}. */
    String[] after() default {};
}
