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
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;

import java.util.Map;

/** Starts neither a web server nor the banner when the application only runs a {@code messenger:*} command. */
class MessengerCommandEnvironmentPostProcessor implements EnvironmentPostProcessor {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        PropertySource<?> commandLine = environment.getPropertySources().get("commandLineArgs");
        Object arguments = commandLine == null ? null : commandLine.getProperty("nonOptionArgs");
        if (arguments != null && MessengerConsole.supports(arguments.toString().split(","))) {
            environment.getPropertySources().addFirst(new MapPropertySource("messengerCommand", Map.of("spring.main.web-application-type", "none", "spring.main.banner-mode", "off")));
        }
    }
}
