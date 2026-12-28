/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.command;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The parsed command line of a command. */
public final class CommandInput {

    private final List<String> arguments = new ArrayList<>();
    private final Map<String, List<String>> options = new HashMap<>();
    private boolean interactive = true;
    private boolean verbose;

    private CommandInput() {
    }

    /** Parses arguments, {@code --name}, {@code --name=value}, {@code --name value}, {@code -n value} and {@code -nvalue}. */
    public static CommandInput parse(CommandDefinition definition, List<String> args) {
        CommandInput input = new CommandInput();
        boolean onlyArguments = false;
        for (int i = 0; i < args.size(); i++) {
            String arg = args.get(i);
            if (onlyArguments || !arg.startsWith("-") || arg.equals("-")) {
                input.arguments.add(arg);
                continue;
            }
            switch (arg) {
                case "--" -> onlyArguments = true;
                case "--no-interaction", "-n" -> input.interactive = false;
                case "-v", "-vv", "-vvv", "--verbose" -> input.verbose = true;
                default -> i = input.parseOption(definition, args, i);
            }
        }

        return input;
    }

    private int parseOption(CommandDefinition definition, List<String> args, int i) {
        String arg = args.get(i);
        String name;
        String value = null;
        if (arg.startsWith("--")) {
            int equals = arg.indexOf('=');
            name = equals < 0 ? arg.substring(2) : arg.substring(2, equals);
            value = equals < 0 ? null : arg.substring(equals + 1);
        } else {
            String shortcut = arg.substring(1, 2);
            name = definition.options().entrySet().stream().filter(entry -> shortcut.equals(entry.getValue().shortcut())).map(Map.Entry::getKey).findFirst().orElse(shortcut);
            value = arg.length() > 2 ? arg.substring(2) : null;
        }
        CommandDefinition.Option option = definition.options().get(name);
        if (option == null) {
            throw new CommandException("The \"%s\" option does not exist.".formatted(arg));
        }
        if (option.value() == null && value != null) {
            throw new CommandException("The \"--%s\" option does not accept a value.".formatted(name));
        }
        if (option.value() != null && value == null) {
            if (++i >= args.size()) {
                throw new CommandException("The \"--%s\" option requires a value.".formatted(name));
            }
            value = args.get(i);
        }
        options.computeIfAbsent(name, key -> new ArrayList<>()).add(value == null ? "" : value);

        return i;
    }

    public List<String> arguments() {
        return Collections.unmodifiableList(arguments);
    }

    public boolean has(String option) {
        return options.containsKey(option);
    }

    /** Returns the last value of an option, or null. */
    public String get(String option) {
        List<String> values = options.get(option);

        return values == null ? null : values.get(values.size() - 1);
    }

    /** Returns the values of an option that can be repeated. */
    public List<String> all(String option) {
        return options.getOrDefault(option, List.of());
    }

    /** Returns the value of an option as a positive integer, or null. */
    public Integer getPositiveInt(String option) {
        String value = get(option);
        if (value == null) {
            return null;
        }
        try {
            int number = Integer.parseInt(value);
            if (number > 0) {
                return number;
            }
        } catch (NumberFormatException e) {
            // reported below
        }
        throw new CommandException("Option \"%s\" must be a positive integer, \"%s\" passed.".formatted(option, value));
    }

    /** Returns the value of an option given in seconds, possibly with decimals, or null. */
    public Duration getSeconds(String option) {
        String value = get(option);
        if (value == null) {
            return null;
        }
        try {
            double seconds = Double.parseDouble(value);
            if (seconds >= 0 && seconds < Integer.MAX_VALUE) {
                return Duration.ofMillis(Math.round(seconds * 1000));
            }
        } catch (NumberFormatException e) {
            // reported below
        }
        throw new CommandException("Option \"%s\" must be a number of seconds, \"%s\" passed.".formatted(option, value));
    }

    public boolean isInteractive() {
        return interactive;
    }

    public boolean isVerbose() {
        return verbose;
    }
}
