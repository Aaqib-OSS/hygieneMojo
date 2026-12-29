package io.github.hygienelabs.hygiene.validator;

import io.github.hygienelabs.hygiene.TestGit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static io.github.hygienelabs.hygiene.TestProjects.write;
import static org.assertj.core.api.Assertions.assertThat;

class WorkTreeTest {

    @TempDir
    Path root;

    @BeforeEach
    void setUp() throws Exception {
        TestGit.init(root);
        write(root, ".gitignore", "target/\n");
        write(root, "a.txt", "a");
        write(root, "b.txt", "b");
        write(root, "module/c.txt", "c");
        TestGit.commitAll(root);
    }

    private WorkTree now() {
        return WorkTree.of(root.toFile()).orElseThrow();
    }

    private List<String> changedSince(WorkTree before) {
        return now().changedSince(before).stream().map(p -> p.getFileName().toString()).toList();
    }

    @Test
    void findsNewChangedAndDeletedFiles() throws Exception {
        WorkTree before = now();
        write(root, "a.txt", "changed");
        write(root, "module/new.txt", "new");
        write(root, "target/ignored.txt", "output");
        Files.delete(root.resolve("b.txt"));

        assertThat(changedSince(before)).containsExactly("a.txt", "b.txt", "new.txt");
    }

    @Test
    void theSameContentIsNoChange() throws Exception {
        write(root, "a.txt", "work of somebody");
        write(root, "build.log", "from mvn verify > build.log");
        WorkTree before = now();
        write(root, "a.txt", "work of somebody");
        write(root, "b.txt", "b");
        write(root, "build.log", "from mvn verify > build.log, and more");

        assertThat(changedSince(before)).isEmpty();
    }

    @Test
    void findsAChangeOnTopOfAnotherOne() throws Exception {
        write(root, "a.txt", "work of somebody");
        write(root, "b.txt", "work of somebody");
        WorkTree before = now();
        write(root, "a.txt", "work of a plugin");
        write(root, "b.txt", "b");

        assertThat(changedSince(before)).containsExactly("a.txt", "b.txt");
    }

    @Test
    void looksOnlyBelowTheDirectory() throws Exception {
        WorkTree before = WorkTree.of(root.resolve("module").toFile()).orElseThrow();
        write(root, "a.txt", "changed");
        write(root, "module/c.txt", "changed");

        assertThat(WorkTree.of(root.resolve("module").toFile()).orElseThrow().changedSince(before))
                .extracting(p -> p.getFileName().toString()).containsExactly("c.txt");
    }

    @Test
    void isEmptyOutsideOfARepository(@TempDir Path other) {
        assertThat(WorkTree.of(other.toFile())).isEmpty();
        assertThat(WorkTree.of(other.resolve("gone").toFile())).isEmpty();
    }
}
