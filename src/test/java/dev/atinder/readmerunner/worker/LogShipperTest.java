package dev.atinder.readmerunner.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.web.client.ResourceAccessException;

import dev.atinder.readmerunner.worker.ApiClient.Job;

class LogShipperTest {

    private final ApiClient api = mock();
    private final Job job = new Job(UUID.randomUUID(), "https://github.com/a/b", "abc123", 1, List.of(), null);
    private final LogShipper logs = new LogShipper(api, job);

    @Test
    void keepsColoursAndDropsEverythingElseATerminalWouldObey() {
        assertThat(LogShipper.clean("\u001b[32mgreen\u001b[0m")).isEqualTo("\u001b[32mgreen\u001b[0m");
        assertThat(LogShipper.clean("\u001b[2K\u001b[1Aa\u001b]0;title\u0007b\u0000c\td")).isEqualTo("abc\td");
    }

    @Test
    void cutsLongLinesWithoutBreakingAnEmoji() {
        String line = "a".repeat(LogShipper.MAX_LENGTH - 1) + "😀";
        assertThat(LogShipper.clean(line)).isEqualTo("a".repeat(LogShipper.MAX_LENGTH - 1));
    }

    @Test
    void linesThatCouldNotBeSentAreSentAgain() {
        doThrow(new ResourceAccessException("API is down")).doNothing().when(api).sendLogs(any(), any());
        logs.add("run", "hello");

        logs.flush();
        logs.flush();
        logs.flush();

        verify(api, times(2)).sendLogs(job, List.of(new LogShipper.Line(0, "run", "hello")));
    }
}
