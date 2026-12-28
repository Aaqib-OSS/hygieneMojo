package io.github.hygienelabs.hygiene.validator;

import com.code_intelligence.jazzer.api.FuzzedDataProvider;
import com.code_intelligence.jazzer.junit.FuzzTest;

import java.time.Duration;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeout;

// a strange command of a plugin must not cost the record of the whole build, and its arguments stay out of it
class ProgramsFuzzTest {

    private static final Duration LIMIT = Duration.ofSeconds(2);

    @FuzzTest(maxDuration = "2m")
    void namesTheProgramsOfAnyCommand(FuzzedDataProvider data) {
        String shell = data.pickValue(new String[]{"", "/bin/sh -c ", "bash -lc ", "cmd /c ", "cmd.exe /X /C "});
        String command = shell + data.consumeRemainingAsString();
        assertTimeout(LIMIT, () -> Programs.in(command));
    }

    @FuzzTest(maxDuration = "2m")
    void leavesOutTheArguments(FuzzedDataProvider data) {
        String shell = data.pickValue(new String[]{"", "/bin/sh -c ", "bash -lc ", "cmd /c "});
        String before = data.consumeString(60);
        String after = data.consumeRemainingAsString();
        // "hunt"er2 is the same word for a shell
        if ((before + after).replaceAll("[\"'\\\\^]", "").contains("hunter2")) return;

        Set<String> programs = Programs.in(shell + before + "curl --user hunter2hunter2 " + after);
        assertThat(programs).isNotEmpty().noneMatch(name -> name.contains("hunter2"));
    }
}
