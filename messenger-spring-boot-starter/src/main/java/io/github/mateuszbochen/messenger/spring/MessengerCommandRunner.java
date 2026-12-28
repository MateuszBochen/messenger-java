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

import io.github.mateuszbochen.messenger.command.CommandIo;
import io.github.mateuszbochen.messenger.command.MessengerConsole;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.SmartLifecycle;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;

/**
 * Runs the {@code messenger:*} command given on the command line, then ends the application: {@code java -jar app.jar messenger:consume async}.
 *
 * <p>When the application is asked to stop, a worker ends its current message before the other beans are destroyed.
 */
public class MessengerCommandRunner implements ApplicationRunner, SmartLifecycle {

    private final Messenger messenger;
    private final ConfigurableApplicationContext context;
    private final IntConsumer exit;
    private final CountDownLatch ended = new CountDownLatch(1);
    private volatile MessengerConsole console;
    private volatile boolean running;

    public MessengerCommandRunner(Messenger messenger, ConfigurableApplicationContext context) {
        this(messenger, context, System::exit);
    }

    MessengerCommandRunner(Messenger messenger, ConfigurableApplicationContext context, IntConsumer exit) {
        this.messenger = messenger;
        this.context = context;
        this.exit = exit;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        String[] command = MessengerArguments.extract(arguments.getSourceArgs());
        if (command.length == 0) {
            return;
        }
        int code;
        console = messenger.createConsole(CommandIo.system());
        try {
            code = running ? console.run(command) : 0;
        } finally {
            ended.countDown();
        }
        exit.accept(running ? SpringApplication.exit(context, () -> code) : code);
    }

    @Override
    public void start() {
        running = true;
    }

    @Override
    public void stop() {
        stop(() -> { });
    }

    @Override
    public void stop(Runnable callback) {
        running = false;
        MessengerConsole started = console;
        if (started == null) {
            callback.run();

            return;
        }
        // Spring waits for the callback, for as long as "spring.lifecycle.timeout-per-shutdown-phase"
        Thread thread = new Thread(() -> {
            try {
                do {
                    // repeated, as the command may not have started its worker yet
                    started.stop();
                } while (!ended.await(100, TimeUnit.MILLISECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            callback.run();
        }, "messenger-stop");
        thread.setDaemon(true);
        thread.start();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /** Stops before all the beans that handlers may use. */
    @Override
    public int getPhase() {
        return Integer.MAX_VALUE;
    }
}
