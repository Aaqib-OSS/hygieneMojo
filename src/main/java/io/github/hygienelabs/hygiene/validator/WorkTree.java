package io.github.hygienelabs.hygiene.validator;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.CRC32;
import java.util.zip.CheckedInputStream;

// the files below a directory that git sees as changed or new. some ways to copy a file aren't in a recording,
// and a program that a plugin starts can write too
public final class WorkTree {

    private static final String NEW = "??";

    private final Path top;
    // path to the state that git gives it, and the content when git knows the file
    private final Map<String, String> changed;

    private WorkTree(Path top, Map<String, String> changed) {
        this.top = top;
        this.changed = changed;
    }

    // empty when git can't tell
    public static Optional<WorkTree> of(File directory) {
        try {
            String top = Commands.gitOutput(directory, "rev-parse", "--show-toplevel");
            // without the locks, a git command of somebody else at the same time doesn't fail
            String status = Commands.gitOutput(directory, "--no-optional-locks", "status", "--porcelain", "-z",
                    "--untracked-files=all", "--no-renames", "--", ".");
            if (top == null || status == null) return Optional.empty();

            Path root = Path.of(top.strip());
            Map<String, String> changed = new HashMap<>();
            for (String entry : status.split("\0")) {
                if (entry.length() < 4) continue;
                String path = entry.substring(3);
                String state = entry.substring(0, 2);
                changed.put(path, state.equals(NEW) ? NEW : state + content(root.resolve(path)));
            }
            return Optional.of(new WorkTree(root, changed));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    // a file that was new before doesn't count: mvn verify > build.log
    public Set<Path> changedSince(WorkTree before) {
        Set<Path> files = new TreeSet<>();
        changed.forEach((path, state) -> {
            String old = before.changed.get(path);
            if (old == null || !old.equals(NEW) && !old.equals(state)) files.add(top.resolve(path));
        });
        // the changes of somebody who works on the project are gone
        before.changed.forEach((path, old) -> {
            if (!old.equals(NEW) && !changed.containsKey(path)) files.add(top.resolve(path));
        });
        return files;
    }

    private static String content(Path file) throws IOException {
        // deleted, or a submodule
        if (!Files.isRegularFile(file)) return "";
        try (CheckedInputStream in = new CheckedInputStream(Files.newInputStream(file), new CRC32())) {
            long size = in.transferTo(OutputStream.nullOutputStream());
            return " " + size + " " + in.getChecksum().getValue();
        }
    }
}
