package io.github.hygienelabs.hygiene.validator;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

// what git knows about the files below a directory, paths are relative to it and use /
// an ignored directory is listed once, with a / at the end, and not file by file
record GitFiles(Set<String> tracked, Set<String> untracked, Set<String> ignored) {

    // empty when git can't answer
    static Optional<GitFiles> of(File directory) {
        try {
            String tracked = Commands.gitOutput(directory, "ls-files", "-z");
            String untracked = Commands.gitOutput(directory, "ls-files", "--others", "--exclude-standard", "-z");
            String ignored = Commands.gitOutput(directory,
                    "ls-files", "--others", "--ignored", "--exclude-standard", "--directory", "-z");
            if (tracked == null || untracked == null || ignored == null) return Optional.empty();

            // a project unpacked into an ignored directory of another repository is not part of that repository
            if (tracked.isEmpty() && Commands.gitOutput(directory, "check-ignore", "-q", ".") != null) {
                return Optional.empty();
            }
            return Optional.of(new GitFiles(paths(tracked), paths(untracked), paths(ignored)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /**
     * @return a message for a git that could not answer, null when git works or when the folder is simply not a
     * repository. A project without git is normal, a git that refuses the folder is not.
     */
    static String problem(File directory) {
        try {
            return message(directory, Commands.gitError(directory, "ls-files", "-z"));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (IOException e) {
            return null;
        }
    }

    static String message(File directory, String error) {
        if (error == null || error.isEmpty()) return null;
        String lower = error.toLowerCase(Locale.ROOT);
        if (lower.contains("not a git repository")) return null;
        if (lower.contains("dubious ownership")) {
            return "git refused to read " + directory + ", because the folder belongs to another user."
                    + " Run 'git config --global --add safe.directory " + repositoryOf(error, directory) + "'"
                    + ", or run the build as the owner of the folder.";
        }
        String firstLine = error.lines().findFirst().orElse(error);
        return "git could not list the files of " + directory + ", so what is committed to it is unknown: "
                + firstLine;
    }

    // git names the folder of the repository in its own text. That is not the project folder when the project sits in
    // a subfolder of the repository, and safe.directory wants the folder of the repository.
    private static String repositoryOf(String error, File directory) {
        String marker = "in repository at '";
        int start = error.indexOf(marker);
        if (start < 0) return directory.getAbsolutePath();
        int from = start + marker.length();
        int end = error.indexOf('\'', from);
        return end > from ? error.substring(from, end) : directory.getAbsolutePath();
    }

    private static Set<String> paths(String output) {
        return output.isEmpty() ? Set.of() : Set.copyOf(List.of(output.split("\0")));
    }
}
