package dev.atinder.readmerunner.sandbox;

import java.util.function.Consumer;

/** Turns raw output into lines, and stops after a limit so endless output can't fill the database. */
class LineSplitter {

    static final int MAX_LINES = 1_500;
    private static final int MAX_LENGTH = 2_000;

    private final Consumer<String> onLine;
    private final StringBuilder line = new StringBuilder();
    private int count;

    LineSplitter(Consumer<String> onLine) {
        this.onLine = onLine;
    }

    void add(char[] buffer, int length) {
        for (int i = 0; i < length; i++) {
            // Progress bars go back to the start of the line with \r instead of starting a new one.
            if (buffer[i] == '\n' || buffer[i] == '\r') {
                finish();
            } else if (line.length() < MAX_LENGTH) {
                line.append(buffer[i]);
            }
        }
    }

    void finish() {
        if (!line.toString().isBlank()) {
            count++;
            if (count <= MAX_LINES) {
                onLine.accept(line.toString());
            } else if (count == MAX_LINES + 1) {
                onLine.accept("... too much output, the rest is hidden");
            }
        }
        line.setLength(0);
    }
}
