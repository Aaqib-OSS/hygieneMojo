package io.github.hygienelabs.hygiene.validator;

import java.io.File;
import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

// which files count in the record of a build, and how they are written there
public final class BuildPlaces {

    // where people and tools keep their keys, passwords and sessions, below the home directory
    static final List<String> SECRETS = List.of(
            ".ssh", ".gnupg", ".password-store", ".netrc", "_netrc", ".git-credentials", ".config/git/credentials",
            ".aws", ".azure", ".config/gcloud", "AppData/Roaming/gcloud", ".kube", ".docker", ".vault-token",
            ".terraform.d", ".config/gh", ".config/hub", "AppData/Roaming/GitHub CLI",
            ".m2/settings.xml", ".m2/settings-security.xml", ".gradle/gradle.properties",
            ".npmrc", ".pypirc", ".cargo/credentials", ".cargo/credentials.toml", ".gem/credentials",
            ".pgpass", ".my.cnf",
            ".claude", ".claude.json", ".codex", ".gemini", ".config/github-copilot",
            ".bash_history", ".zsh_history", "Library/Keychains",
            ".mozilla", ".config/google-chrome", "Library/Application Support/Google/Chrome",
            "Library/Application Support/Firefox", "AppData/Local/Google/Chrome", "AppData/Roaming/Mozilla");

    private final Path root;
    private final Path home;
    private final Path realHome;
    private final List<Path> notCounted;
    private final List<Path> secrets;
    // a build reads and writes the same files again and again
    private final Map<String, Optional<String>> reads = new HashMap<>();
    private final Map<String, Optional<String>> writes = new HashMap<>();

    // notCounted are directories: build output, the local repository and the ones for temporary files
    public BuildPlaces(File root, File home, List<File> notCounted) {
        this.root = real(root.toPath());
        this.home = home.toPath().toAbsolutePath().normalize();
        this.realHome = real(home.toPath());
        this.notCounted = notCounted.stream().map(File::toPath).map(BuildPlaces::real).toList();
        // ~/.aws can be a link
        this.secrets = SECRETS.stream().map(this.home::resolve)
                .flatMap(place -> Stream.of(place, real(place))).distinct().toList();
    }

    // empty when the file is no place for secrets
    Optional<String> read(String path) {
        // a link somewhere else can lead there too
        return reads.computeIfAbsent(path, p -> parse(p).flatMap(file -> Stream.of(file, real(file))
                .filter(place -> secrets.stream().anyMatch(place::startsWith)).findFirst())
                .map(this::belowHome));
    }

    // empty when the file doesn't count
    public Optional<String> written(String path) {
        return writes.computeIfAbsent(path, p -> parse(p).map(BuildPlaces::real)
                .filter(this::counts)
                .map(this::name));
    }

    // with the name that the plugin used, a link can lead to another file on each computer
    Optional<String> socket(String path) {
        return parse(path).map(file -> real(file).startsWith(root) ? name(real(file)) : belowHome(file));
    }

    private boolean counts(Path file) {
        // the project itself can be in a folder for temporary files, on a build server for example
        boolean inProject = file.startsWith(root);
        return notCounted.stream().noneMatch(dir -> file.startsWith(dir) && !(inProject && root.startsWith(dir)))
                // /dev/null and the like
                && !file.startsWith("/dev");
    }

    // relative to the project, or to ~, so that it is the same on another computer
    private String name(Path file) {
        return file.startsWith(root) ? text(root.relativize(file)) : belowHome(file);
    }

    private String belowHome(Path file) {
        return Stream.of(home, realHome).filter(file::startsWith).findFirst()
                .map(dir -> "~/" + text(dir.relativize(file))).orElse(text(file));
    }

    private static String text(Path path) {
        return path.toString().replace(File.separatorChar, '/');
    }

    private static Optional<Path> parse(String path) {
        try {
            return Optional.of(Path.of(path).toAbsolutePath().normalize());
        } catch (InvalidPathException e) {
            // a device on windows, such as \\.\pipe\name
            return Optional.empty();
        }
    }

    // without links. the file can be gone by now, or not be there yet
    static Path real(Path path) {
        Path absolute = path.toAbsolutePath().normalize();
        for (Path existing = absolute; existing != null; existing = existing.getParent()) {
            try {
                return existing.toRealPath().resolve(existing.relativize(absolute));
            } catch (IOException e) {
                // try the folder above
            }
        }
        return absolute;
    }
}
