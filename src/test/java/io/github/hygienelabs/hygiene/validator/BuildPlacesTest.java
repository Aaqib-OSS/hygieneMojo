package io.github.hygienelabs.hygiene.validator;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static io.github.hygienelabs.hygiene.TestProjects.link;
import static io.github.hygienelabs.hygiene.TestProjects.write;
import static org.assertj.core.api.Assertions.assertThat;

class BuildPlacesTest {

    @TempDir
    Path folder;

    private Path project;
    private Path home;
    private BuildPlaces places;

    @BeforeEach
    void setUp() throws IOException {
        home = Files.createDirectories(folder.resolve("home/me"));
        project = Files.createDirectories(home.resolve("work/shop"));
        places = places(project);
    }

    private BuildPlaces places(Path root) {
        List<File> notCounted = List.of(root.resolve("target").toFile(), home.resolve(".m2/repository").toFile(),
                folder.resolve("tmp").toFile());
        return new BuildPlaces(root.toFile(), home.toFile(), notCounted);
    }

    @Test
    void namesAreTheSameOnAnotherComputer() {
        assertThat(places.written(project.resolve("src/A.java").toString())).contains("src/A.java");
        assertThat(places.written(home.resolve(".cache/tool/a.txt").toString())).contains("~/.cache/tool/a.txt");
        assertThat(places.written(folder.resolve("other/a.txt").toString()))
                .contains(BuildPlaces.real(folder).resolve("other/a.txt").toString().replace('\\', '/'));
    }

    @Test
    void outputTheLocalRepositoryAndTemporaryFilesDoNotCount() {
        assertThat(places.written(project.resolve("target/classes/A.class").toString())).isEmpty();
        assertThat(places.written(home.resolve(".m2/repository/a/a.jar").toString())).isEmpty();
        assertThat(places.written(folder.resolve("tmp/a").toString())).isEmpty();
        assertThat(places.written(project.resolve("target/../src/A.java").toString())).contains("src/A.java");
    }

    @Test
    void aProjectInATemporaryFolderStillCounts() throws IOException {
        Path checkout = Files.createDirectories(folder.resolve("tmp/checkout"));

        assertThat(places(checkout).written(checkout.resolve("src/A.java").toString())).contains("src/A.java");
        assertThat(places(checkout).written(checkout.resolve("target/A.class").toString())).isEmpty();
        assertThat(places(checkout).written(folder.resolve("tmp/other").toString())).isEmpty();
    }

    // a link in target that leads into the project is a way to write there
    @Test
    void followsLinks() throws IOException {
        Files.createDirectories(project.resolve("src"));
        link(project.resolve("target/link"), project.resolve("src"));
        write(home, "keys/aws/credentials", "made up");
        link(home.resolve(".aws"), home.resolve("keys/aws"));
        link(project.resolve("target/config"), home.resolve(".aws/credentials"));
        places = places(project);

        assertThat(places.written(project.resolve("target/link/A.java").toString())).contains("src/A.java");
        assertThat(places.read(home.resolve(".aws/credentials").toString())).contains("~/.aws/credentials");
        assertThat(places.read(home.resolve("keys/aws/credentials").toString())).contains("~/keys/aws/credentials");
        assertThat(places.read(project.resolve("target/config").toString())).contains("~/keys/aws/credentials");
    }

    @Test
    void onlyPlacesForSecretsCountWhenAPluginReads() {
        assertThat(places.read(home.resolve(".ssh/id_ed25519").toString())).contains("~/.ssh/id_ed25519");
        assertThat(places.read(home.resolve(".npmrc").toString())).contains("~/.npmrc");
        assertThat(places.read(home.resolve(".npmrc-example").toString())).isEmpty();
        assertThat(places.read(home.resolve(".m2/repository/a.jar").toString())).isEmpty();
        assertThat(places.read(project.resolve(".ssh/id_ed25519").toString())).isEmpty();
        assertThat(places.read("pom.xml")).isEmpty();
    }

    @Test
    void aTextThatIsNoPathDoesNotCount() {
        assertThat(places.written("a\0b")).isEmpty();
        assertThat(places.read("a\0b")).isEmpty();
    }
}
