package io.github.hygienelabs.hygiene.report;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.hygienelabs.hygiene.model.Finding;
import io.github.hygienelabs.hygiene.model.FindingLocation;
import io.github.hygienelabs.hygiene.model.Severity;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GithubStepSummaryWriterTest {

    @TempDir Path tempDir;

    @Test
    void appendsEscapedTableAndDoesNotRepeatFindings() throws Exception {
        Path summary = tempDir.resolve("summary.md");
        Files.writeString(summary, "existing\n");
        Finding finding =
                new Finding(
                        Severity.ERROR,
                        "Validator", "bad | <tag>\nnext", "HM-1",
                        new FindingLocation("src/A.java", 3, 3));
        GithubStepSummaryWriter.append(summary, List.of(finding));
        GithubStepSummaryWriter.append(summary, List.of(finding));
        String text = Files.readString(summary);
        assertThat(text).startsWith("existing");
        assertThat(text).contains("1 error(s), 0 warning(s).");
        assertThat(text).contains("| ERROR | HM-1 | src/A.java:3 | bad \\| &lt;tag&gt; next |");
        assertThat(text.split("HM-1", -1)).hasSize(2);
    }
}
