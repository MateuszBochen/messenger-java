/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.handler;

import io.github.mateuszbochen.messenger.annotation.AsMessageHandler;
import io.github.mateuszbochen.messenger.exception.LogicException;

import java.util.List;

/**
 * The options of a handler.
 *
 * @param bus           the only bus that calls the handler, or null
 * @param fromTransport the only transport whose messages the handler receives, or null
 * @param alias         tells apart several uses of the same handler for one message, or null
 * @param priority      higher comes first
 * @param sign          whether the handler refuses the messages whose signature was not verified
 * @param transport     the transport to route the handled messages to, or null
 * @param before        the handlers this one runs before, as class names or {@code class::method}
 * @param after         the handlers this one runs after, as class names or {@code class::method}
 */
public record HandlerOptions(String bus, String fromTransport, String alias, int priority, boolean sign, String transport, List<String> before, List<String> after) {

    public static final HandlerOptions DEFAULTS = new HandlerOptions(null, null, null, 0, false, null, List.of(), List.of());

    public static HandlerOptions of(AsMessageHandler annotation) {
        String transport = emptyToNull(annotation.transport());
        String fromTransport = emptyToNull(annotation.fromTransport());
        if (transport != null && fromTransport != null && !transport.equals(fromTransport)) {
            throw new LogicException("A handler cannot have different \"transport\" (\"%s\") and \"fromTransport\" (\"%s\") options.".formatted(transport, fromTransport));
        }

        return new HandlerOptions(emptyToNull(annotation.bus()), fromTransport == null ? transport : fromTransport, null, annotation.priority(),
            annotation.sign(), transport, List.of(annotation.before()), List.of(annotation.after()));
    }

    public HandlerOptions withBus(String bus) {
        return new HandlerOptions(bus, fromTransport, alias, priority, sign, transport, before, after);
    }

    public HandlerOptions withFromTransport(String fromTransport) {
        return new HandlerOptions(bus, fromTransport, alias, priority, sign, transport, before, after);
    }

    public HandlerOptions withAlias(String alias) {
        return new HandlerOptions(bus, fromTransport, alias, priority, sign, transport, before, after);
    }

    public HandlerOptions withPriority(int priority) {
        return new HandlerOptions(bus, fromTransport, alias, priority, sign, transport, before, after);
    }

    public HandlerOptions withSign(boolean sign) {
        return new HandlerOptions(bus, fromTransport, alias, priority, sign, transport, before, after);
    }

    private static String emptyToNull(String value) {
        return value.isEmpty() ? null : value;
    }
}
