/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.spring;

import io.github.mateuszbochen.messenger.exception.LogicException;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.core.env.Environment;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * The configuration of the buses and of the transports.
 *
 * @param routing the names of the transports to send each message to, by class name, by package ({@code com.acme.*}) or for all messages ({@code *}). Keys must be written between brackets: {@code messenger.routing[com.acme.OrderPlaced]=async}
 * @param serializer the default serializer
 * @param transports the transports, by name
 * @param failureTransport name of the transport to send failed messages to, after all retries have failed
 * @param rejectRedeliveredMessages whether messages redelivered by the broker are rejected and retried through a new message, instead of being handled directly
 * @param identityStamps whether to add a message id and a causation id to dispatched messages, and a correlation id at the start of each flow
 * @param defaultBus name of the bus to inject by default, required when there are several buses
 * @param buses the message buses, by name; the name is also the name of the bean
 * @param signalDirectory directory where {@code messenger:stop-workers} leaves its signal for the workers of this machine
 */
@ConfigurationProperties("messenger")
public record MessengerProperties(Map<String, List<String>> routing, @DefaultValue Serializer serializer, Map<String, Transport> transports, String failureTransport,
    @DefaultValue("true") boolean rejectRedeliveredMessages, @DefaultValue("false") boolean identityStamps, String defaultBus, Map<String, Bus> buses, Path signalDirectory) {

    public static final String DEFAULT_BUS_NAME = "messenger.bus.default";

    public MessengerProperties {
        routing = routing == null ? Map.of() : routing;
        transports = transports == null ? Map.of() : transports;
        buses = buses == null || buses.isEmpty() ? Map.of(DEFAULT_BUS_NAME, new Bus(new DefaultMiddleware(true, false, true), List.of(), List.of(), false)) : buses;
        failureTransport = emptyToNull(failureTransport);
        defaultBus = emptyToNull(defaultBus);
        if (defaultBus == null && buses.size() == 1) {
            defaultBus = buses.keySet().iterator().next();
        }
        if (defaultBus == null) {
            throw new LogicException("Invalid Messenger configuration: set \"messenger.default-bus\", as there are several buses.");
        }
        if (!buses.containsKey(defaultBus)) {
            throw new LogicException("Invalid Messenger configuration: the default bus \"%s\" is not configured. Available buses are: \"%s\".".formatted(defaultBus, String.join("\", \"", buses.keySet())));
        }
    }

    /** Reads the configuration before the beans exist, to know which buses to register. */
    static MessengerProperties bind(Environment environment) {
        return Binder.get(environment).bindOrCreate("messenger", MessengerProperties.class);
    }

    private static String emptyToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    /**
     * @param defaultSerializer "json", "interop", or the name of a {@code MessageSerializer} bean
     * @param signingSecret secrets used to sign messages. List several to rotate them: the first one signs, all of them verify
     * @param allowedPackages packages whose classes can be decoded, in addition to the classes annotated with {@code @AsMessage}, handled, or routed
     */
    public record Serializer(@DefaultValue("json") String defaultSerializer, List<String> signingSecret, List<String> allowedPackages) {
        public Serializer {
            signingSecret = signingSecret == null ? List.of() : signingSecret;
            allowedPackages = allowedPackages == null ? List.of() : allowedPackages;
        }
    }

    /**
     * @param dsn the address of the transport, such as {@code in-memory://} or {@code sync://}. Its scheme selects the {@code TransportFactory} bean
     * @param serializer "json", "interop", or the name of a {@code MessageSerializer} bean, instead of the default serializer
     * @param sign whether to sign every message sent to this transport, and to refuse the messages that are not signed
     * @param claimCheck stores large messages outside of the transport
     * @param options options for the transport factory
     * @param failureTransport name of the transport to send failed messages to, instead of the global one
     * @param outbox name or DSN of the transport that stores the messages inside the current database transaction; consume that transport to forward them to this one. A DSN creates a transport named after this one, with an ".outbox" suffix
     * @param inbox name of the {@code Inbox} bean that records the handled messages, so that a redelivered message is not handled twice
     * @param retryStrategy when to retry the messages that failed
     * @param cooldownStrategy stops consuming this transport for a while after its messages fail
     * @param rateLimiter limits how fast messages are handled
     * @param priority order in which {@code messenger:consume --all} consumes this transport, higher comes first
     * @param consumable whether {@code messenger:consume} consumes this transport when its name is not given
     */
    public record Transport(String dsn, String serializer, @DefaultValue("false") boolean sign, ClaimCheck claimCheck, Map<String, Object> options, String failureTransport,
        String outbox, String inbox, @DefaultValue RetryStrategy retryStrategy, @DefaultValue CooldownStrategy cooldownStrategy, RateLimiter rateLimiter,
        @DefaultValue("0") int priority, @DefaultValue("true") boolean consumable) {

        public Transport {
            options = options == null ? Map.of() : options;
            serializer = emptyToNull(serializer);
            failureTransport = emptyToNull(failureTransport);
            outbox = emptyToNull(outbox);
            inbox = emptyToNull(inbox);
        }

        /** Lets a transport be configured with its DSN only. */
        public static Transport of(String dsn) {
            return new Transport(dsn, null, false, null, null, null, null, null, RetryStrategy.defaults(), CooldownStrategy.disabled(), null, 0, true);
        }

        Transport withOutbox(String outbox) {
            return new Transport(dsn, serializer, sign, claimCheck, options, failureTransport, outbox, inbox, retryStrategy, cooldownStrategy, rateLimiter, priority, consumable);
        }
    }

    /**
     * @param store name of the {@code KeyValueStore} bean that stores the messages. Claims are never removed: the store must expire them
     * @param maxSize maximum size of an encoded message, in bytes, before it is stored
     */
    public record ClaimCheck(String store, int maxSize) {
        public ClaimCheck {
            if (store == null || store.isBlank() || maxSize < 1) {
                throw new LogicException("Invalid Messenger configuration: a \"claim-check\" needs a \"store\" and a positive \"max-size\".");
            }
        }
    }

    /**
     * @param bean name of a {@code RetryStrategy} bean, which replaces the other options
     * @param maxRetries maximum number of retries
     * @param delay time to wait before the first retry
     * @param multiplier multiplies the delay for each retry
     * @param maxDelay maximum delay, 0 for none
     * @param jitter randomness to apply to the delay, between 0 and 1
     */
    public record RetryStrategy(String bean, @DefaultValue("3") int maxRetries, @DefaultValue("1s") Duration delay, @DefaultValue("2") double multiplier,
        @DefaultValue("0") Duration maxDelay, @DefaultValue("0.1") double jitter) {

        static RetryStrategy defaults() {
            return new RetryStrategy(null, 3, Duration.ofSeconds(1), 2, Duration.ZERO, 0.1);
        }
    }

    /**
     * @param enabled whether to use a cooldown
     * @param bean name of a {@code CooldownStrategy} bean, which replaces the other options
     * @param failureThreshold number of failures in a row that start a cooldown
     * @param delay duration of the first cooldown
     * @param multiplier multiplies the duration for each further failure in a row
     * @param maxDelay maximum duration, 0 for none
     * @param jitter randomness to apply to the duration, between 0 and 1
     */
    public record CooldownStrategy(@DefaultValue("false") boolean enabled, String bean, @DefaultValue("5") int failureThreshold, @DefaultValue("1s") Duration delay,
        @DefaultValue("2") double multiplier, @DefaultValue("60s") Duration maxDelay, @DefaultValue("0.1") double jitter) {

        static CooldownStrategy disabled() {
            return new CooldownStrategy(false, null, 5, Duration.ofSeconds(1), 2, Duration.ofSeconds(60), 0.1);
        }
    }

    /**
     * @param bean name of a {@code RateLimiter} bean, which replaces the other options
     * @param limit number of messages each worker process can handle during the interval
     * @param interval the interval
     */
    public record RateLimiter(String bean, @DefaultValue("0") int limit, @DefaultValue("1s") Duration interval) {
    }

    /**
     * @param defaultMiddleware the middleware every bus has by default
     * @param middleware the additional middleware, in order: "validation", "transaction", "transaction:" and the name of a transaction manager, "logging", or the name of a {@code Middleware} bean
     * @param messages the classes or interfaces of the messages this bus accepts, all when empty
     * @param unwrapExceptions whether to throw the exception of a handler itself, when only one handler failed
     */
    public record Bus(@DefaultValue DefaultMiddleware defaultMiddleware, List<String> middleware, List<Class<?>> messages, @DefaultValue("false") boolean unwrapExceptions) {
        public Bus {
            middleware = middleware == null ? List.of() : middleware;
            messages = messages == null ? List.of() : messages;
        }
    }

    /**
     * @param enabled whether to add the default middleware. Without them, the configured middleware must send and handle messages
     * @param allowNoHandlers whether a message without handler is accepted
     * @param allowNoSenders whether a message without transport is accepted
     */
    public record DefaultMiddleware(@DefaultValue("true") boolean enabled, @DefaultValue("false") boolean allowNoHandlers, @DefaultValue("true") boolean allowNoSenders) {
    }
}
