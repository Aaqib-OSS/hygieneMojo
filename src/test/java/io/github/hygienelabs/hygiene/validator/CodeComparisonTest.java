package io.github.hygienelabs.hygiene.validator;

import io.github.hygienelabs.hygiene.validator.CodeComparison.ChangedClass;
import io.github.hygienelabs.hygiene.validator.CodeComparison.Kind;
import io.github.hygienelabs.hygiene.validator.CodeComparison.Module;
import io.github.hygienelabs.hygiene.validator.CodeComparison.Source;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.tools.StandardLocation;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.github.hygienelabs.hygiene.TestProjects.write;
import static org.assertj.core.api.Assertions.assertThat;

class CodeComparisonTest {

    private static final List<String> OPTIONS = List.of("--release", "17", "-g");

    @TempDir
    Path root;

    private CodeComparison comparison;

    @BeforeEach
    void setUp() {
        comparison = new CodeComparison(root.resolve("work"));
    }

    // name of a class and its source, the other way round than a list of files
    private List<Source> sources(String folder, Map<String, String> files) throws IOException {
        List<Source> sources = new ArrayList<>();
        for (Map.Entry<String, String> file : files.entrySet()) {
            sources.add(new Source("src/" + file.getKey(), file.getKey(), write(root.resolve(folder), file.getKey(), file.getValue())));
        }
        return sources;
    }

    // builds the new version first, like mvn compile does
    private void compare(Map<String, String> before, Map<String, String> now, List<String> options) throws IOException {
        List<Source> sources = sources("now", now);
        assertThat(CodeCompiler.compile(sources.stream().map(Source::file).toList(), options, List.of(), root.resolve("build")))
                .isNull();
        comparison.compare(module(sources("before", before), sources, options));
    }

    private Module module(List<Source> before, List<Source> now, List<String> options) {
        Path classes = root.resolve("build/classes");
        return new Module("demo", before, now, classes, List.of(classes), List.of(), options);
    }

    @Test
    void theSame() throws IOException {
        compare(Map.of("p/A.java", "package p; class A { class B {} }"),
                Map.of("p/A.java", "package p;\n class A { class B {} }"), OPTIONS);

        assertThat(comparison.isSame()).isTrue();
        assertThat(comparison.files()).isEqualTo(1);
        assertThat(comparison.classes()).isEqualTo(2);
    }

    @Test
    void anotherOrderIsNamedButStillTheSame() throws IOException {
        compare(Map.of("A.java", "class A { int a; int b; }"), Map.of("A.java", "class A { int b; int a; }"), OPTIONS);

        assertThat(comparison.changed()).containsExactly(new ChangedClass("A", "src/A.java", Kind.ORDER, List.of()));
        assertThat(comparison.isSame()).isTrue();
    }

    @Test
    void nothingToCompareIsNotTheSame() throws IOException {
        assertThat(comparison.isSame()).isFalse();

        compare(Map.of("A.java", "// nothing"), Map.of("A.java", "// nothing here"), OPTIONS);

        assertThat(comparison.isSame()).isFalse();
        assertThat(comparison.unknown()).containsExactly(Map.entry("src/A.java", "no class comes from it"));
    }

    @Test
    void comparesThePackageInfoToo() throws IOException {
        compare(Map.of("p/package-info.java", "/** Old. */ package p;", "q/package-info.java", "package q;"),
                Map.of("p/package-info.java", "/** New. */ package p;", "q/package-info.java", "@Deprecated package q;"),
                OPTIONS);

        assertThat(comparison.unknown()).isEmpty();
        assertThat(comparison.changed()).extracting(ChangedClass::name).containsExactly("q.package-info");
    }

    @Test
    void codeThatDoesNotCompileIsUnknown() throws IOException {
        compare(Map.of("A.java", "class A {\n int }"), Map.of("A.java", "class A {}"), OPTIONS);
        assertThat(comparison.unknown().get("src/A.java"))
                .isEqualTo("the old version doesn't compile: A.java:2: <identifier> expected");

        CodeComparison other = new CodeComparison(root.resolve("other"));
        other.compare(module(sources("before", Map.of("A.java", "class A {}")), sources("now", Map.of("A.java", "class A { B b; }")),
                OPTIONS));
        assertThat(other.unknown().get("src/A.java")).startsWith("it doesn't compile: A.java:1: cannot find symbol");
        assertThat(other.isSame()).isFalse();
        assertThat(other.files()).isEqualTo(1);
    }

    @Test
    void anUnknownOptionIsNoAnswer() throws IOException {
        comparison.compare(module(sources("before", Map.of("A.java", "class A {}")), sources("now", Map.of("A.java", "class A {}")),
                List.of("--no-such-option")));

        assertThat(comparison.unknown().get("src/A.java")).contains("--no-such-option");
    }

    // the build used another option, so its class is not the one that is compared here
    @Test
    void theBuildHasToAgree() throws IOException {
        List<Source> now = sources("now", Map.of("A.java", "class A { void a(int x) {} }", "B.java", "class B {}"));
        assertThat(CodeCompiler.compile(now.stream().map(Source::file).toList(), List.of("--release", "17", "-parameters"),
                List.of(), root.resolve("build"))).isNull();
        Files.delete(root.resolve("build/classes/B.class"));

        comparison.compare(module(sources("before", Map.of("A.java", "class A { void a(int y) {} }")), now, OPTIONS));

        assertThat(comparison.unknown()).containsOnlyKeys("src/A.java", "src/B.java").containsValue(CodeComparison.OTHER_CLASS);
        assertThat(comparison.changed()).isEmpty();
        assertThat(comparison.isSame()).isFalse();
    }

    @Test
    void aBrokenClassFromTheBuildIsUnknown() throws IOException {
        List<Source> now = sources("now", Map.of("A.java", "class A {}"));
        write(root, "build/classes/A.class", "text");

        comparison.compare(module(List.of(), now, OPTIONS));

        assertThat(comparison.unknown()).containsOnlyKeys("src/A.java");
    }

    // List was java.util.List, until a class with that name came into the package
    @Test
    void aNewClassCanHideAnotherOne() throws IOException {
        String user = "package p; import java.util.*; class A { List a; }";
        compare(Map.of("p/A.java", user, "p/B.java", "package p; class B { }"),
                Map.of("p/A.java", "// new\n" + user, "p/B.java", "package p; /* new */ class B { }",
                        "p/List.java", "package p; class List {}"),
                OPTIONS);

        assertThat(comparison.unknown()).containsExactly(Map.entry("src/p/A.java", "the old version could mean another class"));
        assertThat(comparison.changed()).containsExactly(new ChangedClass("p.List", "src/p/List.java", Kind.NEW, List.of()));
    }

    // no class has this annotation, only the processor sees it
    private static final String NAMED = "@interface Named { String value(); } ";

    @Test
    void annotationProcessorsRunLikeInTheBuild() throws IOException {
        List<String> options = new ArrayList<>(OPTIONS);
        options.addAll(List.of("-processorpath", testClasses(), "-processor", NamedProcessor.class.getName()));
        String annotation = "@java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.SOURCE) " + NAMED;

        compare(Map.of("A.java", annotation + "@Named(\"old\") class A {}"),
                Map.of("A.java", annotation + "@Named(\"new\") class A {}"), options);

        assertThat(comparison.unknown()).isEmpty();
        assertThat(comparison.changed()).extracting(ChangedClass::name).containsExactly("ANames", "names.txt");
        assertThat(comparison.changed().get(0).members()).containsExactly("NAME");
    }

    private static String testClasses() {
        return Path.of(java.net.URI.create(NamedProcessor.class.getProtectionDomain().getCodeSource().getLocation().toString()))
                .toString();
    }

    /** Writes a class and a text with the value of the annotation. */
    @SupportedAnnotationTypes("Named")
    public static final class NamedProcessor extends AbstractProcessor {

        @Override
        public SourceVersion getSupportedSourceVersion() {
            return SourceVersion.latest();
        }

        @Override
        public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
            for (TypeElement annotation : annotations) {
                for (Element element : round.getElementsAnnotatedWith(annotation)) {
                    String value = element.getAnnotationMirrors().get(0).getElementValues().values().iterator().next().toString();
                    String name = element.getSimpleName() + "Names";
                    try (Writer code = processingEnv.getFiler().createSourceFile(name, element).openWriter();
                            Writer text = processingEnv.getFiler()
                                    .createResource(StandardLocation.CLASS_OUTPUT, "", "names.txt", element).openWriter()) {
                        code.write("class " + name + " { static final String NAME = " + value + "; }");
                        text.write(value);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                }
            }
            return true;
        }
    }
}
