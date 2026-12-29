/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.amqp;

import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;
import io.github.mateuszbochen.messenger.exception.LogicException;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The options of a transport, see {@link AmqpTransportFactory}.
 *
 * @param tls            null without TLS
 * @param confirmTimeout null to publish without waiting for confirms
 */
record AmqpOptions(String host, int port, String vhost, String login, String password, AmqpTls tls, Exchange exchange, Map<String, Queue> queues, Delay delay,
    boolean autoSetup, int prefetchCount, Duration confirmTimeout, Duration readTimeout, Duration connectTimeout, Duration rpcTimeout,
    Integer heartbeat, Integer frameMax, Integer channelMax, String connectionName) {

    record Exchange(String name, String type, String defaultPublishRoutingKey, boolean durable, boolean autoDelete, Map<String, Object> arguments, Map<String, Binding> bindings) {
    }

    record Queue(Binding binding, boolean durable, boolean exclusive, boolean autoDelete, Map<String, Object> arguments, Map<String, Binding> bindings) {
    }

    /** @param keys never empty: the empty key binds without a routing key */
    record Binding(List<String> keys, Map<String, Object> arguments) {
    }

    /** @param granularity in milliseconds, 0 to round delays to two significant digits */
    record Delay(String exchangeName, String queueNamePattern, Map<String, Object> arguments, long granularity, boolean dailyQueues) {
    }

    private static final Pattern DSN = Pattern.compile("amqps?://(?:(?<user>[^:@/?#]*)(?::(?<password>[^@/?#]*))?@)?(?<host>\\[[^]]*]|[^:/?#@]*)(?::(?<port>\\d{1,5}))?(?<path>/[^?#]*)?(?:\\?(?<query>[^#]*))?");
    private static final Pattern QUERY_KEY = Pattern.compile("([^\\[\\]]+)((?:\\[[^\\[\\]]*])*)");
    private static final Set<String> INTEGER_ARGUMENTS = Set.of("x-delay", "x-expires", "x-max-length", "x-max-length-bytes", "x-max-priority", "x-message-ttl", "x-delivery-limit");

    static AmqpOptions parse(String dsn, Map<String, Object> options) {
        Matcher matcher = DSN.matcher(dsn);
        if (!matcher.matches()) {
            // the DSN can hold credentials
            throw new InvalidArgumentException("The given AMQP DSN is invalid. Special characters of its user and password must be URL encoded.");
        }
        Map<String, Object> merged = new LinkedHashMap<>(options);
        parseQuery(matcher.group("query")).forEach((name, value) -> merged.merge(name, value, AmqpOptions::merge));
        Reader reader = new Reader("", merged);

        boolean isTls = dsn.startsWith("amqps://");
        String path = matcher.group("path") == null ? "" : matcher.group("path").replaceAll("^/+|/+$", "");
        String[] parts = path.isEmpty() ? new String[0] : path.split("/");
        String host = emptyToNull(matcher.group("host"));
        Integer port = reader.getInteger("port", 0);
        String login = reader.getString("user");
        String loginAlias = reader.getString("login");
        String password = reader.getString("password");
        String optionHost = reader.getString("host");
        String optionVhost = reader.getString("vhost");

        AmqpTls tls = new AmqpTls(reader.getString("cacert"), reader.getString("cert"), reader.getString("key"), reader.getBoolean("verify", true));
        Exchange exchange = readExchange(reader.getMap("exchange"), parts.length > 1 ? parts[1] : "messages");
        // an exchange can have an empty name, but not a queue
        Map<String, Queue> queues = readQueues(reader, parts.length > 1 ? parts[1] : "messages");
        Duration confirmTimeout = reader.getSeconds("confirm_timeout", Duration.ofSeconds(10));
        Duration readTimeout = reader.getSeconds("read_timeout", null);
        String connectionName = reader.getString("connection_name");
        Integer prefetchCount = reader.getInteger("prefetch_count", 0);

        AmqpOptions parsed = new AmqpOptions(
            host != null ? host.replaceAll("^\\[|]$", "") : optionHost == null ? "localhost" : optionHost,
            matcher.group("port") != null ? Integer.parseInt(matcher.group("port")) : port != null ? port : isTls ? 5671 : 5672,
            parts.length > 0 ? decode(parts[0]) : optionVhost == null ? "/" : optionVhost,
            matcher.group("user") != null ? decode(matcher.group("user")) : login != null ? login : loginAlias,
            matcher.group("password") != null ? decode(matcher.group("password")) : password,
            isTls ? tls : null,
            exchange,
            queues,
            readDelay(reader.getMap("delay")),
            reader.getBoolean("auto_setup", true),
            prefetchCount == null ? 0 : prefetchCount,
            confirmTimeout.isZero() ? null : confirmTimeout,
            // a worker that waits for messages must still be able to stop
            readTimeout == null || readTimeout.isZero() ? Duration.ofSeconds(1) : readTimeout,
            reader.getSeconds("connect_timeout", null),
            reader.getSeconds("rpc_timeout", null),
            reader.getInteger("heartbeat", 0),
            reader.getInteger("frame_max", 0),
            reader.getInteger("channel_max", 0),
            connectionName == null ? "messenger" : connectionName);
        reader.end();

        return parsed;
    }

    /** Leaves the password out. */
    @Override
    public String toString() {
        return "AmqpOptions[host=%s, port=%d, vhost=%s, exchange=%s, queues=%s]".formatted(host, port, vhost, exchange.name(), queues.keySet());
    }

    private static Exchange readExchange(Reader reader, String defaultName) {
        // an empty name is the default exchange of the broker
        Object givenName = reader.get("name");
        String name = givenName == null ? defaultName : givenName.toString();
        String type = reader.getString("type");
        Map<String, Binding> bindings = new LinkedHashMap<>();
        reader.getMap("bindings").asMaps().forEach((source, binding) -> {
            if (binding.getList("binding_keys").isEmpty()) {
                throw new InvalidArgumentException("The \"binding_keys\" option must be a non-empty list for the exchange \"%s\" of the AMQP Messenger transport.".formatted(source));
            }
            bindings.put(source, readBinding(binding));
            binding.end();
        });
        Exchange exchange = new Exchange(name, type == null ? "fanout" : type, reader.getString("default_publish_routing_key"), reader.getBoolean("durable", true),
            reader.getBoolean("auto_delete", false), reader.getArguments("arguments"), bindings);
        reader.end();

        return exchange;
    }

    private static Map<String, Queue> readQueues(Reader reader, String defaultName) {
        Object value = reader.get("queues");
        if (!(value instanceof Map<?, ?>) && !(value instanceof Collection<?>)) {
            boolean hasDefault = value == null || value.toString().isEmpty() || Reader.toBoolean("queues", value);

            return hasDefault ? Map.of(defaultName, new Queue(new Binding(List.of(""), Map.of()), true, false, false, Map.of(), Map.of())) : Map.of();
        }
        Map<String, Queue> queues = new LinkedHashMap<>();
        // a list of names is enough for queues without options
        Map<String, Reader> given = value instanceof Collection<?> names
            ? names.stream().collect(Collectors.toMap(String::valueOf, name -> new Reader("queues." + name, Map.of()), (a, b) -> a, LinkedHashMap::new))
            : reader.getMap("queues").asMaps();
        given.forEach((name, queue) -> {
            Map<String, Binding> bindings = new LinkedHashMap<>();
            queue.getMap("bindings").asMaps().forEach((exchange, binding) -> {
                bindings.put(exchange, readBinding(binding));
                binding.end();
            });
            queues.put(name, new Queue(readBinding(queue), queue.getBoolean("durable", true), queue.getBoolean("exclusive", false),
                queue.getBoolean("auto_delete", false), queue.getArguments("arguments"), bindings));
            queue.end();
        });

        return Collections.unmodifiableMap(queues);
    }

    private static Binding readBinding(Reader reader) {
        List<String> keys = reader.getList("binding_keys");

        return new Binding(keys.isEmpty() ? List.of("") : keys, reader.getArguments("binding_arguments"));
    }

    private static Delay readDelay(Reader reader) {
        String exchangeName = reader.getString("exchange_name");
        String pattern = reader.getString("queue_name_pattern");
        Integer granularity = reader.getInteger("granularity", 1);
        Delay delay = new Delay(exchangeName == null ? "delays" : exchangeName, pattern == null ? "delay_%exchange_name%_%routing_key%_%delay%" : pattern,
            reader.getArguments("arguments"), granularity == null ? 0 : granularity, reader.getBoolean("daily_delay_queues", false));
        reader.end();

        return delay;
    }

    /** Reads nested options, such as {@code queues[orders][binding_keys][]=new}. */
    private static Map<String, Object> parseQuery(String query) {
        Map<String, Object> options = new LinkedHashMap<>();
        for (String pair : query == null ? new String[0] : query.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            String[] parts = pair.split("=", 2);
            Matcher key = QUERY_KEY.matcher(decodeQuery(parts[0]));
            if (!key.matches()) {
                throw new InvalidArgumentException("The query of the given AMQP DSN is invalid.");
            }
            Map<String, Object> target = options;
            String name = key.group(1);
            String rest = key.group(2);
            while (!rest.isEmpty()) {
                target = asMap(target.compute(name, (k, value) -> value instanceof Map ? value : new LinkedHashMap<String, Object>()));
                int end = rest.indexOf(']');
                name = rest.substring(1, end);
                if (name.isEmpty()) {
                    name = String.valueOf(target.size());
                }
                rest = rest.substring(end + 1);
            }
            target.put(name, parts.length == 1 ? "" : decodeQuery(parts[1]));
        }

        return options;
    }

    private static Object merge(Object option, Object queryOption) {
        if (!(option instanceof Map) || !(queryOption instanceof Map)) {
            return queryOption;
        }
        Map<String, Object> merged = new LinkedHashMap<>(asMap(option));
        asMap(queryOption).forEach((name, value) -> merged.merge(name, value, AmqpOptions::merge));

        return merged;
    }

    private static Map<String, Object> asMap(Object value) {
        @SuppressWarnings("unchecked")
        Map<String, Object> map = (Map<String, Object>) value;

        return map;
    }

    private static String decodeQuery(String value) {
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new InvalidArgumentException("The given AMQP DSN is not properly URL encoded.");
        }
    }

    /** Unlike in a query, a plus sign means itself in the other parts of a DSN. */
    private static String decode(String value) {
        return decodeQuery(value.replace("+", "%2B"));
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    /** Reads options whatever source they come from, and tells the ones that nothing reads. */
    private static final class Reader {
        private final String path;
        private final Map<String, Object> options = new LinkedHashMap<>();
        private final Set<String> unread;

        private Reader(String path, Map<?, ?> options) {
            this.path = path;
            options.forEach((name, value) -> this.options.put(String.valueOf(name), value));
            this.unread = new LinkedHashSet<>(this.options.keySet());
        }

        private Object get(String name) {
            // option names follow the conventions of Symfony or Spring
            Object value = null;
            for (String alias : List.of(name, name.replace('_', '-'))) {
                unread.remove(alias);
                value = value == null ? options.get(alias) : value;
            }

            return value;
        }

        private String getString(String name) {
            Object value = get(name);

            return value == null ? null : emptyToNull(value.toString());
        }

        private Integer getInteger(String name, int min) {
            String value = getString(name);
            if (value == null) {
                return null;
            }
            try {
                int number = Integer.parseInt(value.trim());
                if (number >= min) {
                    return number;
                }
            } catch (NumberFormatException e) {
                // reported below
            }
            throw invalid(name, "an integer greater than or equal to " + min);
        }

        private Duration getSeconds(String name, Duration defaultValue) {
            String value = getString(name);
            if (value == null) {
                return defaultValue;
            }
            try {
                double seconds = Double.parseDouble(value.trim());
                if (seconds >= 0 && seconds * 1000 <= Integer.MAX_VALUE) {
                    return Duration.ofMillis((long) Math.ceil(seconds * 1000));
                }
            } catch (NumberFormatException e) {
                // reported below
            }
            throw invalid(name, "a positive number of seconds");
        }

        private boolean getBoolean(String name, boolean defaultValue) {
            String value = getString(name);

            return value == null ? defaultValue : toBoolean(getPath(name), value);
        }

        private static boolean toBoolean(String name, Object value) {
            return switch (value.toString().toLowerCase(Locale.ROOT)) {
                case "1", "true", "on", "yes" -> true;
                case "0", "false", "off", "no" -> false;
                default -> throw new InvalidArgumentException("The option \"%s\" of the AMQP Messenger transport must be a boolean.".formatted(name));
            };
        }

        private Reader getMap(String name) {
            Object value = get(name);
            if (value == null || value.toString().isEmpty()) {
                return new Reader(getPath(name), Map.of());
            }
            if (value instanceof Map<?, ?> map) {
                return new Reader(getPath(name), map);
            }
            throw invalid(name, "a map");
        }

        /** Returns the options grouped under each name. */
        private Map<String, Reader> asMaps() {
            Map<String, Reader> readers = new LinkedHashMap<>();
            for (String name : options.keySet()) {
                // the names are chosen by the user, so they have no alias
                unread.remove(name);
                Object value = options.get(name);
                if (value != null && !(value instanceof Map) && !value.toString().isEmpty()) {
                    throw invalid(name, "a map");
                }
                readers.put(name, new Reader(getPath(name), value instanceof Map<?, ?> map ? map : Map.of()));
            }

            return readers;
        }

        /** Accepts lists, maps by index, as properties files and queries give them, and single values. */
        private List<String> getList(String name) {
            Object value = get(name);
            Collection<?> values = value == null || value.toString().isEmpty() ? List.of()
                : value instanceof Map<?, ?> map ? map.values() : value instanceof Collection<?> list ? list : List.of(value);

            return values.stream().map(item -> item == null ? "" : item.toString()).toList();
        }

        private Map<String, Object> getArguments(String name) {
            Map<String, Object> arguments = new LinkedHashMap<>(getMap(name).options);
            for (String argument : INTEGER_ARGUMENTS) {
                arguments.computeIfPresent(argument, (key, value) -> {
                    try {
                        return Long.parseLong(value.toString().trim());
                    } catch (NumberFormatException e) {
                        throw invalid(name + "." + argument, "an integer");
                    }
                });
            }

            return Collections.unmodifiableMap(arguments);
        }

        private void end() {
            if (!unread.isEmpty()) {
                throw new LogicException("Invalid option(s) \"%s\" passed to the AMQP Messenger transport.".formatted(
                    unread.stream().map(this::getPath).collect(Collectors.joining("\", \""))));
            }
        }

        private String getPath(String name) {
            return path.isEmpty() ? name : path + "." + name;
        }

        private InvalidArgumentException invalid(String name, String expected) {
            return new InvalidArgumentException("The option \"%s\" of the AMQP Messenger transport must be %s.".formatted(getPath(name), expected));
        }
    }
}
