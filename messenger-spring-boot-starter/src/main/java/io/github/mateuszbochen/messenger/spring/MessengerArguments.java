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

import io.github.mateuszbochen.messenger.command.MessengerConsole;

import java.util.Arrays;
import java.util.regex.Pattern;

/** Finds the {@code messenger:*} command in the command line of an application. */
final class MessengerArguments {

    /** Matches the properties that the command line gives to Spring, which are not options of the command. */
    private static final Pattern PROPERTY = Pattern.compile("--(?:[\\w-]+\\.[^=]*|debug|trace)(?:=.*)?", Pattern.DOTALL);

    private MessengerArguments() {
    }

    /** Returns the name of the command and its arguments, or an empty array when the command line has no command. */
    static String[] extract(String... args) {
        String[] command = Arrays.stream(args).filter(arg -> !PROPERTY.matcher(arg).matches()).toArray(String[]::new);

        return MessengerConsole.supports(command) ? command : new String[0];
    }
}
