package dev.atinder.readmerunner.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

class LineSplitterTest {

    private final List<String> lines = new ArrayList<>();
    private final LineSplitter splitter = new LineSplitter(lines::add);

    private void add(String text) {
        splitter.add(text.toCharArray(), text.length());
    }

    @Test
    void joinsPiecesAndSplitsProgressBars() {
        add("hel");
        add("lo\n\n10%\r20%\r\nno newline at the end");
        splitter.finish();

        assertThat(lines).containsExactly("hello", "10%", "20%", "no newline at the end");
    }

    @Test
    void stopsAfterTheLimit() {
        for (int i = 0; i < LineSplitter.MAX_LINES * 2; i++) {
            add("spam\n");
        }
        assertThat(lines).hasSize(LineSplitter.MAX_LINES + 1);
        assertThat(lines.getLast()).contains("hidden");
    }
}
