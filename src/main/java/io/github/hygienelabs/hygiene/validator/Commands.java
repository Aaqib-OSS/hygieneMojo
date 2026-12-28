package io.github.hygienelabs.hygiene.validator;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

final class Commands {

    static final Duration TIMEOUT = Duration.ofSeconds(30);

    private Commands() {}

    record Result(int exitCode, String output) {}

    // empty when the command does not finish in time
    static Optional<Result> run(ProcessBuilder builder, Duration timeout) throws IOException, InterruptedException {
        Process process = builder.start();
        // reading on this thread would block until the process ends and make the timeout useless
        CompletableFuture<String> output = CompletableFuture.supplyAsync(() -> read(process.getInputStream()));
        try {
            String text = output.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) return Optional.empty();
            return Optional.of(new Result(process.exitValue(), text));
        } catch (TimeoutException e) {
            return Optional.empty();
        } catch (ExecutionException e) {
            throw new IOException("could not read the output of " + builder.command(), e.getCause());
        } finally {
            process.destroyForcibly();
        }
    }

    static ProcessBuilder git(File dir, List<String> args) {
        ProcessBuilder builder = new ProcessBuilder("git").directory(dir);
        // Rediscover the worktree from dir, but keep the index selected by a commit hook.
        builder.environment().remove("GIT_DIR");
        builder.environment().remove("GIT_WORK_TREE");
        // git translates its own messages, and the checks below read them, so ask for English
        builder.environment().put("LC_ALL", "C");
        builder.command().addAll(args);
        return builder;
    }

    // the text git wrote to its error stream when the command fails, null when it succeeds or does not finish
    static String gitError(File dir, String... args) throws IOException, InterruptedException {
        ProcessBuilder builder = git(dir, List.of(args));
        Process process = builder.start();
        CompletableFuture<String> output = CompletableFuture.supplyAsync(() -> read(process.getInputStream()));
        CompletableFuture<String> error = CompletableFuture.supplyAsync(() -> read(process.getErrorStream()));
        try {
            String text = error.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            output.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            if (!process.waitFor(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) return null;
            return process.exitValue() == 0 ? null : text.strip();
        } catch (TimeoutException e) {
            return null;
        } catch (ExecutionException e) {
            throw new IOException("could not read the output of " + builder.command(), e.getCause());
        } finally {
            process.destroyForcibly();
        }
    }

    // null when the command fails or hangs
    static String gitOutput(File dir, String... args) throws IOException, InterruptedException {
        return run(git(dir, List.of(args)).redirectError(ProcessBuilder.Redirect.DISCARD), TIMEOUT)
                .filter(r -> r.exitCode() == 0)
                .map(Result::output)
                .orElse(null);
    }

    private static String read(InputStream stream) {
        try {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
