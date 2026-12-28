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

import static org.junit.jupiter.api.Assertions.*;

import io.github.mateuszbochen.messenger.spring.app.TestApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Runs the commands as a user does: in a process of their own. */
@Timeout(120)
class MessengerCommandLineTest {

    private static Process start(Path output, String... args) throws IOException {
        List<String> command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-cp", System.getProperty("java.class.path"), TestApplication.class.getName()));
        command.addAll(List.of(args));

        return new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile()).start();
    }

    @Test
    void endsTheCurrentMessageWhenTheProcessIsTerminated(@TempDir Path directory) throws Exception {
        Path output = directory.resolve("out");
        Process process = start(output, "messenger:consume", "async", "--messenger.transports.async=preloaded://");
        try {
            while (process.isAlive() && !Files.readString(output).contains("HANDLING")) {
                Thread.sleep(50);
            }
            process.destroy();
            assertTrue(process.waitFor(30, TimeUnit.SECONDS));
        } finally {
            process.destroyForcibly();
        }

        String text = Files.readString(output);
        assertTrue(text.contains("HANDLED preloaded"), text);
        assertTrue(text.indexOf("HANDLED") < text.indexOf("DESTROYED"), text);
        assertFalse(text.contains("Tomcat"), "no web server is needed");
    }

    @Test
    void returnsTheExitCodeOfTheCommand(@TempDir Path directory) throws Exception {
        Path output = directory.resolve("out");
        Process success = start(output, "messenger:consume", "async", "--limit=1", "--messenger.transports.async=preloaded://");
        assertEquals(0, success.waitFor(), () -> output.toString());
        assertTrue(Files.readString(output).contains("HANDLED"));

        assertEquals(1, start(output, "messenger:consume", "unknown", "--messenger.transports.async=preloaded://").waitFor());
        assertTrue(Files.readString(output).contains("The receiver \"unknown\" does not exist"));
    }
}
