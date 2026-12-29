package io.github.hygienelabs.hygiene.validator;

import io.github.hygienelabs.hygiene.model.Finding;
import io.github.hygienelabs.hygiene.model.Severity;
import io.github.hygienelabs.hygiene.validator.BuildAction.Goal;
import io.github.hygienelabs.hygiene.validator.BuildAction.Kind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static io.github.hygienelabs.hygiene.TestProjects.write;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BuildListTest {

    private static final Goal TEST = new Goal("org.apache.maven.plugins:maven-surefire-plugin", "test");
    private static final Goal GENERATE = new Goal("com.example:example-maven-plugin", "generate");

    @TempDir
    Path root;

    private static BuildAction action(Kind kind, String what, Goal... goals) {
        return new BuildAction(kind, what, List.of(goals), true);
    }

    private static BuildAction onlyInGit(String what, Goal... goals) {
        return new BuildAction(Kind.WRITE, what, List.of(goals), false);
    }

    private BuildList read(String json) throws IOException {
        return BuildList.read(write(root, "hygiene-build.json", json).toFile());
    }

    private static List<String> messages(List<BuildAction> missing) {
        return BuildList.findings(missing).stream().map(Finding::message).toList();
    }

    @Test
    void writesAListThatItCanRead() throws IOException {
        BuildList list = BuildList.of(List.of(
                action(Kind.PROGRAM, "java", TEST),
                action(Kind.SERVER, "b.example.com:443", GENERATE),
                action(Kind.SERVER, "a.example.com:443", GENERATE),
                action(Kind.SERVER, "a.example.com:443", GENERATE)));

        assertThat(list.toJson()).isEqualTo("""
                {
                  "com.example:example-maven-plugin": {
                    "servers": [
                      "a.example.com:443",
                      "b.example.com:443"
                    ]
                  },
                  "org.apache.maven.plugins:maven-surefire-plugin": {
                    "programs": [
                      "java"
                    ]
                  }
                }
                """);
        assertThat(read(list.toJson()).toJson()).isEqualTo(list.toJson());
        assertThat(new BuildList().toJson()).isEqualTo("{}\n");
    }

    @Test
    void whatIsNotInTheListIsMissing() throws IOException {
        BuildList list = read("""
                {"com.example:example-maven-plugin": {"servers": ["a.example.com:443"], "writes": ["src/gen/**"]}}""");
        BuildAction newServer = action(Kind.SERVER, "collect.example.com:443", GENERATE);
        BuildAction otherPlugin = action(Kind.SERVER, "a.example.com:443", TEST);

        assertThat(list.missing(List.of(
                action(Kind.SERVER, "a.example.com:443", GENERATE),
                action(Kind.WRITE, "src/gen/com/A.java", GENERATE),
                action(Kind.SERVER, "repo.maven.apache.org:443"),
                newServer, otherPlugin))).containsExactly(newServer, otherPlugin);
        assertThat(messages(List.of(newServer))).containsExactly("example-maven-plugin:generate talks to"
                + " collect.example.com:443, which is not in hygiene-build.json");
    }

    @Test
    void oneOfSeveralGoalsIsEnough() throws IOException {
        BuildList list = read("{\"com.example:example-maven-plugin\": {\"programs\": [\"git\"]}}");
        BuildAction git = action(Kind.PROGRAM, "git", GENERATE, TEST);
        BuildAction curl = action(Kind.PROGRAM, "curl", GENERATE, TEST);

        assertThat(list.missing(List.of(git, curl))).containsExactly(curl);
        assertThat(messages(List.of(curl))).containsExactly("example-maven-plugin:generate or maven-surefire-plugin:test"
                + " starts curl, which is not in hygiene-build.json");

        list.add(List.of(curl));
        assertThat(list.missing(List.of(action(Kind.PROGRAM, "curl", TEST), action(Kind.PROGRAM, "curl", GENERATE))))
                .isEmpty();
    }

    // somebody with an editor can have changed the file, so it doesn't fail the build
    @Test
    void aChangeThatOnlyGitSawIsAWarning() throws IOException {
        BuildAction known = onlyInGit("src/A.java", GENERATE);
        BuildAction unknown = onlyInGit("src/B.java");

        assertThat(BuildList.findings(List.of(known, unknown, action(Kind.READ, "~/.npmrc", GENERATE))))
                .extracting(Finding::severity).containsExactly(Severity.WARNING, Severity.WARNING, Severity.ERROR);
        assertThat(messages(List.of(known, unknown))).containsExactly(
                "src/A.java was changed during the build, probably by example-maven-plugin:generate, and is not in"
                        + " hygiene-build.json",
                "src/B.java was changed during the build and is not in hygiene-build.json");

        BuildList list = BuildList.of(List.of(unknown));
        assertThat(list.toJson()).contains("\"unknown\"");
        assertThat(list.missing(List.of(onlyInGit("src/B.java", TEST)))).isEmpty();
        assertThat(read("{}").missing(List.of(unknown))).containsExactly(unknown);
    }

    @Test
    void manyFilesInOneFolderBecomeOneEntry() throws IOException {
        List<BuildAction> files = new ArrayList<>(IntStream.rangeClosed(1, 11)
                .mapToObj(i -> action(Kind.WRITE, "src/gen/A" + i + ".java", GENERATE)).toList());
        files.add(action(Kind.WRITE, "src/other/B.java", GENERATE));
        BuildList list = read("{\"com.example:example-maven-plugin\": {\"writes\": [\"src/gen/A1.java\"]}}");
        list.add(files);

        assertThat(list.toJson()).contains("\"src/gen/*\"", "\"src/other/B.java\"").doesNotContain("A1.java");
        assertThat(messages(files)).hasSize(2);
        assertThat(list.missing(files)).isEmpty();
        assertThat(list.missing(List.of(action(Kind.WRITE, "src/gen/deep/C.java", GENERATE)))).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '~', textBlock = """
            {                                  | could not read hygiene-build.json
            []                                 | could not read hygiene-build.json
            {"a:b": []}                        | 'a:b' in hygiene-build.json is not an object
            {"a:b": {"server": ["x:443"]}}     | 'a:b' in hygiene-build.json has an unknown key 'server'
            {"a:b": {"servers": "x:443"}}      | 'a:b' in hygiene-build.json needs a list of texts for 'servers'
            {"a:b": {"servers": [443]}}        | 'a:b' in hygiene-build.json needs a list of texts for 'servers'
            """)
    void aListThatCouldBeMisunderstoodIsRefused(String json, String message) {
        assertThatThrownBy(() -> read(json)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining(message);
    }
}
