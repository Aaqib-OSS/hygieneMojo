package io.github.hygienelabs.hygiene.validator;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.IOException;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

// javac of the jdk that runs maven, the same one that the compiler plugin normally uses
final class CodeCompiler {

    private CodeCompiler() {}

    /** Compiles into {@code directory/classes}. Returns the first error, or null when it worked. */
    static String compile(List<Path> files, List<String> options, List<Path> classpath, Path directory)
            throws IOException {
        Path classes = Files.createDirectories(directory.resolve("classes"));
        if (files.isEmpty()) return null;
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        if (javac == null) return "Maven runs on a Java without a compiler";

        List<String> arguments = new ArrayList<>(options);
        arguments.addAll(List.of(
                "-d", classes.toString(),
                "-s", Files.createDirectories(directory.resolve("generated")).toString(),
                "-cp", classpath.stream().map(Path::toString).collect(Collectors.joining(File.pathSeparator)),
                // without one, javac also looks for sources on the classpath
                "-sourcepath", Files.createDirectories(directory.resolve("no-sources")).toString(),
                "-implicit:none",
                // otherwise a package-info without annotations has no class to compare
                "-Xpkginfo:always"));

        DiagnosticCollector<JavaFileObject> problems = new DiagnosticCollector<>();
        try (StandardJavaFileManager manager = javac.getStandardFileManager(problems, Locale.ENGLISH, null)) {
            boolean worked = javac.getTask(Writer.nullWriter(), manager, problems, arguments, null,
                    manager.getJavaFileObjectsFromPaths(files)).call();
            return worked ? null : firstError(problems.getDiagnostics());
        } catch (RuntimeException e) {
            // an option that this javac doesn't know, or a problem in an annotation processor
            return String.valueOf(e.getMessage()).lines().findFirst().orElse("");
        }
    }

    private static String firstError(List<Diagnostic<? extends JavaFileObject>> problems) {
        return problems.stream()
                .filter(problem -> problem.getKind() == Diagnostic.Kind.ERROR)
                .findFirst()
                .map(problem -> {
                    String message = problem.getMessage(Locale.ENGLISH).lines().findFirst().orElse("");
                    if (problem.getSource() == null) return message;
                    return Path.of(problem.getSource().getName()).getFileName() + ":" + problem.getLineNumber()
                            + ": " + message;
                })
                .orElse("javac failed without a message");
    }
}
