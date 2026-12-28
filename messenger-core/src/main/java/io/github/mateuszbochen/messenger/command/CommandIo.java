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

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Writes the output of a command, and asks questions. The results go to the standard output, everything else to the error output. */
public final class CommandIo {

    private final BufferedReader in;
    private final PrintStream out;
    private final PrintStream err;

    public CommandIo(BufferedReader in, PrintStream out, PrintStream err) {
        this.in = in;
        this.out = out;
        this.err = err;
    }

    public static CommandIo system() {
        return new CommandIo(new BufferedReader(new InputStreamReader(System.in)), System.out, System.err);
    }

    public void line(String line) {
        out.println(line);
    }

    public void note(String line) {
        err.println(line);
    }

    /** @param headers can be empty */
    public void table(List<String> headers, List<List<String>> rows) {
        List<List<String>> lines = new ArrayList<>(rows);
        if (!headers.isEmpty()) {
            lines.add(0, headers);
        }
        int columns = lines.stream().mapToInt(List::size).max().orElse(0);
        int[] widths = new int[columns];
        for (List<String> line : lines) {
            for (int i = 0; i < line.size(); i++) {
                widths[i] = Math.max(widths[i], line.get(i).length());
            }
        }
        for (int row = 0; row < lines.size(); row++) {
            out.println(formatRow(lines.get(row), widths));
            if (row == 0 && !headers.isEmpty()) {
                out.println(formatRow(Arrays.stream(widths).mapToObj("-"::repeat).toList(), widths));
            }
        }
    }

    private static String formatRow(List<String> cells, int[] widths) {
        StringBuilder row = new StringBuilder();
        for (int i = 0; i < cells.size(); i++) {
            row.append("  ").append(cells.get(i)).append(" ".repeat(widths[i] - cells.get(i).length()));
        }

        return row.toString().stripTrailing();
    }

    public boolean confirm(String question) {
        return ask(question + " (yes/no) [no]").toLowerCase(Locale.ROOT).startsWith("y");
    }

    /** Asks until the answer is one of the choices. An empty answer selects the first one. */
    public String choose(String question, List<String> choices) {
        while (true) {
            String answer = ask("%s (%s) [%s]".formatted(question, String.join("/", choices), choices.get(0)));
            if (answer.isEmpty()) {
                return choices.get(0);
            }
            if (choices.contains(answer)) {
                return answer;
            }
            note("Value \"%s\" is invalid.".formatted(answer));
        }
    }

    private String ask(String question) {
        err.print(question + " ");
        err.flush();
        try {
            String answer = in.readLine();
            if (answer == null) {
                throw new CommandException("Aborted: the input ended before the question was answered.");
            }

            return answer.trim();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
