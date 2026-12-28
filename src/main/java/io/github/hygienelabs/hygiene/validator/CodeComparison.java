package io.github.hygienelabs.hygiene.validator;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Compiles the old and the new version of the changed files and compares the classes. Only says that two classes are
 * the same when it knows that: whatever goes wrong ends in {@link #unknown()}.
 */
public final class CodeComparison {

    static final String OTHER_CLASS = "the class in target/classes isn't the one that javac makes of this file."
            + " Compile first, with the same Java version";

    public enum Kind { CHANGED, ORDER, NEW, REMOVED }

    /**
     * A Java file.
     *
     * @param path how the user knows it, below the root of the repository
     * @param packagePath the path below its source root, such as {@code com/example/App.java}
     * @param file the version to compile
     */
    public record Source(String path, String packagePath, Path file) {}

    /**
     * A project of the build.
     *
     * @param name a name for a folder, no other module has it
     * @param before the old versions of the changed files
     * @param now their new versions
     * @param classes where the build put the classes
     * @param outputs what other modules have on their classpath for this one, a folder or a jar
     * @param classpath the dependencies
     * @param options what javac is told to do
     */
    public record Module(String name, List<Source> before, List<Source> now, Path classes,
                         Collection<Path> outputs, List<Path> classpath, List<String> options) {}

    /**
     * A class that isn't the same.
     *
     * @param name the name of the class, or the path of another file that an annotation processor writes
     * @param file the path of its source file
     * @param kind what happened to it
     * @param members the names of the methods and fields that are different
     */
    public record ChangedClass(String name, String file, Kind kind, List<String> members) {}

    private record Output(byte[] bytes, ClassContent content) {}

    private final Path directory;
    // what other modules find on their classpath, and the old classes that belong in front of it
    private final Map<Path, Path> oldClasses = new HashMap<>();
    private final Set<String> oldTypes = new HashSet<>();
    private final Set<String> newTypes = new TreeSet<>();

    private final Set<String> files = new TreeSet<>();
    private int classes;
    private final List<ChangedClass> changed = new ArrayList<>();
    private final SortedMap<String, String> unknown = new TreeMap<>();

    /** Everything is compiled into this folder, which has to be empty. */
    public CodeComparison(Path directory) {
        this.directory = directory;
    }

    /** How many files were compared, or should have been. */
    public int files() {
        return files.size();
    }

    public int classes() {
        return classes;
    }

    public List<ChangedClass> changed() {
        return List.copyOf(changed);
    }

    /** The files it can't tell anything about, with the reason. */
    public SortedMap<String, String> unknown() {
        return new TreeMap<>(unknown);
    }

    /** Whether the changes leave everything as it is, apart from the order of methods and fields. */
    public boolean isSame() {
        return classes > 0 && unknown.isEmpty() && changed.stream().allMatch(c -> c.kind() == Kind.ORDER);
    }

    public void unknown(Module module, String reason) {
        for (Source source : sources(module)) {
            files.add(source.path());
            unknown.put(source.path(), reason);
        }
    }

    /** Modules have to come in the order of the build. */
    public void compare(Module module) throws IOException {
        Path old = directory.resolve("old").resolve(module.name());
        Path now = directory.resolve("new").resolve(module.name());
        String problem = compile(module.before(), module, withOldClasses(module.classpath()), old);
        if (problem == null) {
            module.outputs().forEach(output -> oldClasses.put(output, old.resolve("classes")));
        } else {
            unknown(module, "the old version doesn't compile: " + problem);
            return;
        }
        problem = compile(module.now(), module, module.classpath(), now);
        if (problem != null) {
            unknown(module, "it doesn't compile: " + problem);
            return;
        }

        sources(module).forEach(source -> files.add(source.path()));
        Set<String> withClasses = new HashSet<>();
        SortedMap<String, Output> before = outputs(old.resolve("classes"), module, withClasses);
        SortedMap<String, Output> after = outputs(now.resolve("classes"), module, withClasses);
        checkBuild(module, after);
        checkNewTypes(module, before, after);
        for (Source source : sources(module)) {
            if (!withClasses.contains(source.path())) unknown.putIfAbsent(source.path(), "no class comes from it");
        }
        compare(module, before, after);
    }

    private static String compile(List<Source> sources, Module module, List<Path> classpath, Path directory)
            throws IOException {
        List<Path> all = new ArrayList<>(List.of(module.classes()));
        all.addAll(classpath);
        return CodeCompiler.compile(sources.stream().map(Source::file).toList(), module.options(), all, directory);
    }

    private List<Path> withOldClasses(List<Path> classpath) {
        return classpath.stream()
                .flatMap(entry -> Stream.concat(Stream.ofNullable(oldClasses.get(entry)), Stream.of(entry)))
                .toList();
    }

    private SortedMap<String, Output> outputs(Path directory, Module module, Set<String> withClasses)
            throws IOException {
        SortedMap<String, Output> outputs = new TreeMap<>();
        try (Stream<Path> found = Files.walk(directory)) {
            for (Path file : found.filter(Files::isRegularFile).toList()) {
                String path = directory.relativize(file).toString().replace(File.separatorChar, '/');
                byte[] bytes = Files.readAllBytes(file);
                ClassContent content = null;
                if (path.endsWith(".class")) {
                    try {
                        content = ClassContent.read(bytes);
                    } catch (IllegalArgumentException e) {
                        unknown.putIfAbsent(source(path, null, module), "can't read its class: " + e.getMessage());
                    }
                    withClasses.add(source(path, content, module));
                }
                outputs.put(path, new Output(bytes, content));
            }
        }
        return outputs;
    }

    // the build made its classes of the new files too. if they are different, other options, an old version
    // of the file or a tool that changes classes are at work, and the comparison would miss that
    private void checkBuild(Module module, SortedMap<String, Output> after) throws IOException {
        for (Map.Entry<String, Output> entry : after.entrySet()) {
            ClassContent content = entry.getValue().content();
            if (content == null) continue;
            Path built = module.classes().resolve(entry.getKey());
            if (!Files.isRegularFile(built)) {
                if (entry.getKey().endsWith("package-info.class")) continue;
                unknown.putIfAbsent(source(entry.getKey(), content, module), OTHER_CLASS);
                continue;
            }
            try {
                ClassContent expected = ClassContent.read(Files.readAllBytes(built));
                if (expected.differenceTo(content) != ClassContent.Difference.CODE) continue;
            } catch (IllegalArgumentException e) {
                // a compiler or a tool that writes something unknown into the class
            }
            unknown.putIfAbsent(source(entry.getKey(), content, module), OTHER_CLASS);
        }
    }

    // the old files are compiled against the classes of today. a type that is new there can hide another one
    // with the same name, which the old version meant
    private void checkNewTypes(Module module, SortedMap<String, Output> before, SortedMap<String, Output> after) {
        before.keySet().forEach(path -> oldTypes.add(outerType(path)));
        after.keySet().stream().map(CodeComparison::outerType).filter(type -> !oldTypes.contains(type))
                .forEach(newTypes::add);
        for (Map.Entry<String, Output> entry : before.entrySet()) {
            ClassContent content = entry.getValue().content();
            if (content != null && newTypes.stream().anyMatch(content::mentions)) {
                unknown.putIfAbsent(source(entry.getKey(), content, module), "the old version could mean another class");
            }
        }
    }

    private void compare(Module module, SortedMap<String, Output> before, SortedMap<String, Output> after) {
        Set<String> paths = new TreeSet<>(before.keySet());
        paths.addAll(after.keySet());
        for (String path : paths) {
            Output old = before.get(path);
            Output now = after.get(path);
            ClassContent content = now != null ? now.content() : old.content();
            String source = source(path, content, module);
            if (path.endsWith(".class")) classes++;
            if (unknown.containsKey(source)) continue;

            String name = content == null ? path : content.name();
            if (old == null) {
                changed.add(new ChangedClass(name, source, Kind.NEW, List.of()));
            } else if (now == null) {
                changed.add(new ChangedClass(name, source, Kind.REMOVED, List.of()));
            } else if (!Arrays.equals(old.bytes(), now.bytes())) {
                compare(name, source, old, now);
            }
        }
    }

    private void compare(String name, String source, Output old, Output now) {
        if (old.content() == null || now.content() == null) {
            changed.add(new ChangedClass(name, source, Kind.CHANGED, List.of()));
            return;
        }
        switch (old.content().differenceTo(now.content())) {
            case CODE -> changed.add(new ChangedClass(name, source, Kind.CHANGED,
                    List.copyOf(old.content().differentMembers(now.content()))));
            case ORDER -> changed.add(new ChangedClass(name, source, Kind.ORDER, List.of()));
            case NONE -> { }
        }
    }

    private static List<Source> sources(Module module) {
        return Stream.concat(module.now().stream(), module.before().stream()).toList();
    }

    // the file that a class comes from
    private static String source(String path, ClassContent content, Module module) {
        String packagePath = content != null && content.sourcePath() != null
                ? content.sourcePath() : outerType(path) + ".java";
        return sources(module).stream().filter(source -> source.packagePath().equals(packagePath))
                .map(Source::path).findFirst().orElse(packagePath);
    }

    private static String outerType(String path) {
        String type = path.replaceFirst("\\.class$", "");
        int nested = type.indexOf('$', type.lastIndexOf('/') + 2);
        return nested < 0 ? type : type.substring(0, nested);
    }
}
