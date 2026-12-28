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

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Describes the command line of a command.
 *
 * @param usage     the arguments, as shown in the help
 * @param options   the options by name
 */
public record CommandDefinition(String name, String description, String usage, Map<String, Option> options) {

    /**
     * @param shortcut the one-letter name, or null
     * @param value    the name of the value as shown in the help, or null when the option is a flag
     */
    public record Option(String shortcut, String value, String description) {
    }

    public static CommandDefinition of(String name, String description, String usage) {
        return new CommandDefinition(name, description, usage, new LinkedHashMap<>());
    }

    CommandDefinition option(String name, String shortcut, String value, String description) {
        options.put(name, new Option(shortcut, value, description));

        return this;
    }
}
