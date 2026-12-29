package io.github.hygienelabs.hygiene.report;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.hygienelabs.hygiene.model.Finding;
import io.github.hygienelabs.hygiene.model.FindingLocation;
import io.github.hygienelabs.hygiene.model.Severity;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GithubStepSummaryWriterTest {

    @TempDir Path tempDir;

    @Test
    void appendsEscapedTable() throws Exception {
        Path summary = tempDir.resolve("summary.md");
        Files.writeString(summary, "existing\n");
        Files.writeString(summary, "existing\n");
        Finding finding =
                new Finding(
                        Severity.ERROR,
                        "Validator", "bad | <tag>\nnext", "HM-1",
                        new FindingLocation("src/A.java", 3, 3));
        GithubStepSummaryWriter.append(summary, List.of(finding));
        String text = Files.readString(summary);
        assertThat(text).startsWith("existing");
        assertThat(text).contains("1 error(s), 0 warning(s).");
        assertThat(text).contains("| ERROR | HM-1 | src/A.java:3 | bad \\| &lt;tag&gt; next |");
        assertThat(text.split("HM-1", -1)).hasSize(2);
    }

    @Test
    void sameFindingInTwoModulesIsAppendedForBoth() throws Exception {
        Path summary = tempDir.resolve("summary.md");
        Files.writeString(summary, "existing\n");
        MavenProject root = new MavenProject();
        root.setFile(tempDir.resolve("pom.xml").toFile());
        Finding finding =
                new Finding(
                        Severity.ERROR,
                        "Validator",
                        "message",
                        "HM-1",
                        new FindingLocation("pom.xml", 3, 3));
        for (String module : List.of("a", "b")) {
            List<Finding> all =
                    ReactorFindings.add(
                            root,
                            module.equals("a") ? 1 : 2,
                            List.of(finding),
                            tempDir.resolve(module).toFile(),
                            tempDir.toFile());
            List<Finding> fresh =
                    ReactorFindings.markSummaryWritten(
                            root, all, GithubStepSummaryWriter.MAX_FINDINGS);
            GithubStepSummaryWriter.append(summary, fresh, all.size());
        }
        String text = Files.readString(summary);
        assertThat(text).contains("a/pom.xml:3").contains("b/pom.xml:3");
        assertThat(text.split("HM-1", -1)).hasSize(3);
        List<Finding> again =
                ReactorFindings.add(
                        root, 1, List.of(finding), tempDir.resolve("a").toFile(), tempDir.toFile());
        assertThat(
                        ReactorFindings.markSummaryWritten(
                                root, again, GithubStepSummaryWriter.MAX_FINDINGS))
                .isEmpty();
    }
}
