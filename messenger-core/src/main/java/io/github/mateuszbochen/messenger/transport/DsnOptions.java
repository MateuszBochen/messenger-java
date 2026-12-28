/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.transport;

import io.github.mateuszbochen.messenger.exception.InvalidArgumentException;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Internal: reads the options given in the query of a DSN. */
public final class DsnOptions {

    private DsnOptions() {
    }

    /** Returns the given options, completed by the ones of the DSN query. */
    public static Map<String, Object> merge(String dsn, Map<String, Object> options) {
        Map<String, Object> merged = new LinkedHashMap<>();
        int question = dsn.indexOf('?');
        if (question >= 0) {
            for (String pair : dsn.substring(question + 1).split("&")) {
                if (!pair.isEmpty()) {
                    String[] parts = pair.split("=", 2);
                    merged.put(decode(parts[0]), parts.length == 1 ? "" : decode(parts[1]));
                }
            }
        }
        merged.putAll(options);

        return merged;
    }

    public static boolean getBoolean(Map<String, Object> options, String option, String transportName) {
        Object value = options.getOrDefault(option, false);

        return switch (String.valueOf(value).toLowerCase(Locale.ROOT)) {
            case "1", "true", "on", "yes" -> true;
            case "0", "false", "off", "no", "" -> false;
            default -> throw new InvalidArgumentException("The \"%s\" option of the \"%s\" transport must be a boolean.".formatted(option, transportName));
        };
    }

    private static String decode(String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }
}
