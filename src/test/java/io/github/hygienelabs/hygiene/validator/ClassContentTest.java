package io.github.hygienelabs.hygiene.validator;

import io.github.hygienelabs.hygiene.validator.ClassContent.Difference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class ClassContentTest {

    @TempDir
    Path directory;

    private int compiled;

    private Map<String, byte[]> compile(String source, String... options) throws IOException {
        Path work = Files.createDirectories(directory.resolve("compiled" + compiled++));
        Path file = Files.writeString(work.resolve("A.java"), source);
        assertThat(CodeCompiler.compile(List.of(file), List.of(options), List.of(), work)).isNull();
        Map<String, byte[]> classes = new TreeMap<>();
        try (Stream<Path> found = Files.walk(work.resolve("classes"))) {
            for (Path path : found.filter(Files::isRegularFile).toList()) {
                classes.put(path.getFileName().toString(), Files.readAllBytes(path));
            }
        }
        return classes;
    }

    private Difference difference(String before, String after, String... options) throws IOException {
        Map<String, byte[]> old = compile(before, options);
        Map<String, byte[]> now = compile(after, options);
        assertThat(old).isNotEmpty();
        assertThat(now.keySet()).isEqualTo(old.keySet());
        return old.keySet().stream()
                .map(name -> ClassContent.read(old.get(name)).differenceTo(ClassContent.read(now.get(name))))
                .max(Difference::compareTo).orElseThrow();
    }

    static Stream<Arguments> theSame() {
        return Stream.of(
                arguments("a comment and empty lines", "class A { /** old */ int a() { return 1; } }",
                        "class A {\n\n  /** new */\n  int a() {\n    // why\n    return 1;\n  }\n}"),
                arguments("an import", "import java.util.*; class A { List<String> a; }",
                        "import java.util.List; class A { List<String> a; }"),
                arguments("the name of a local variable", "class A { int a(int x) { int y = x + 1; return y; } }",
                        "class A { int a(int z) { int sum = z + 1; return sum; } }"),
                arguments("the name in a lambda", "class A { java.util.function.IntUnaryOperator a = x -> x + 1; }",
                        "class A { java.util.function.IntUnaryOperator a = y -> y + 1; }"),
                arguments("braces and parentheses", "class A { int a(int x) { if (x > 1) return 1; return 2 + (3 * x); } }",
                        "class A { int a(int x) { if (x > 1) { return 1; } return 2 + 3 * x; } }"),
                arguments("another way to write a number", "class A { int a = 1_000; long b = 0x10L; }",
                        "class A { int a = 1000; long b = 16L; }"),
                arguments("an annotation for the compiler", "class A { @SuppressWarnings(\"unused\") void a() {} }",
                        "class A { void a() {} }"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource
    void theSame(String change, String before, String after) throws IOException {
        assertThat(difference(before, after, "-g")).isEqualTo(Difference.NONE);
    }

    static Stream<Arguments> onlyTheOrder() {
        return Stream.of(
                arguments("methods", "class A { int a() { return 1; } String b() { return \"x\" + a(); } }",
                        "class A { String b() { return \"x\" + a(); } int a() { return 1; } }"),
                arguments("fields", "class A { int a; String b; }", "class A { String b; int a; }"),
                arguments("nested classes", "class A { class B {} class C { int c; } }",
                        "class A { class C { int c; } class B {} }"),
                // both lambdas get another number
                arguments("methods with lambdas",
                        "class A { Runnable a() { return () -> System.gc(); } Runnable b() { return () -> System.exit(1); } }",
                        "class A { Runnable b() { return () -> System.exit(1); } Runnable a() { return () -> System.gc(); } }"),
                arguments("methods with lambdas in lambdas",
                        "class A { void a() { run(() -> run(() -> System.gc())); } void b() { run(() -> run(() -> b())); }"
                                + " static void run(Runnable r) { r.run(); } }",
                        "class A { void b() { run(() -> run(() -> b())); } void a() { run(() -> run(() -> System.gc())); }"
                                + " static void run(Runnable r) { r.run(); } }"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource
    void onlyTheOrder(String change, String before, String after) throws IOException {
        assertThat(difference(before, after)).isEqualTo(Difference.ORDER);
    }

    static Stream<Arguments> otherCode() {
        return Stream.of(
                arguments("a number", "class A { int a() { return 5; } }", "class A { int a() { return 6; } }"),
                arguments("a comparison", "class A { int a(int x) { if (x < 3) return 1; return 2; } }",
                        "class A { int a(int x) { if (x <= 3) return 1; return 2; } }"),
                arguments("a text", "class A { String a() { return \"color\"; } }",
                        "class A { String a() { return \"colour\"; } }"),
                arguments("a constant", "class A { static final int N = 1; }", "class A { static final int N = 2; }"),
                arguments("the parts of a text",
                        "class A { String a(int x) { return \"a\" + x + \"b\"; } String b(int x) { return \"c\" + x + \"d\"; } }",
                        "class A { String a(int x) { return \"c\" + x + \"d\"; } String b(int x) { return \"a\" + x + \"b\"; } }"),
                arguments("cases of a switch",
                        "class A { int a(int x) { switch (x) { case 1: return 10; case 2: return 20; default: return 0; } } }",
                        "class A { int a(int x) { switch (x) { case 2: return 10; case 1: return 20; default: return 0; } } }"),
                arguments("cases that are far apart",
                        "class A { int a(int x) { switch (x) { case 1: return 1; case 900: return 2; default: return 0; } } }",
                        "class A { int a(int x) { switch (x) { case 1: return 1; case 901: return 2; default: return 0; } } }"),
                arguments("bodies of lambdas",
                        "class A { Runnable a() { return () -> System.gc(); } Runnable b() { return () -> System.exit(1); } }",
                        "class A { Runnable a() { return () -> System.exit(1); } Runnable b() { return () -> System.gc(); } }"),
                arguments("two lambdas in a method",
                        "class A { void a(java.util.List<Runnable> l) { l.add(() -> System.gc()); l.add(() -> System.exit(1)); } }",
                        "class A { void a(java.util.List<Runnable> l) { l.add(() -> System.exit(1)); l.add(() -> System.gc()); } }"),
                // the outer lambdas look the same when only the names of the inner ones are left out
                arguments("bodies of lambdas in lambdas",
                        "class A { void a() { run(() -> run(() -> System.gc())); } void b() { run(() -> run(() -> b())); }"
                                + " static void run(Runnable r) { r.run(); } }",
                        "class A { void a() { run(() -> run(() -> b())); } void b() { run(() -> run(() -> System.gc())); }"
                                + " static void run(Runnable r) { r.run(); } }"),
                arguments("the order of an enum", "enum A { X, Y }", "enum A { Y, X }"),
                arguments("the order of static values", "class A { static int n; static int a = n++; static int b = n++; }",
                        "class A { static int n; static int b = n++; static int a = n++; }"),
                arguments("the parts of a record", "record A(int x, int y) {}", "record A(int y, int x) {}"),
                arguments("the visibility", "class A { public void a() {} }", "class A { private void a() {} }"),
                arguments("synchronized", "class A { synchronized void a() {} }", "class A { void a() {} }"),
                arguments("a generic type", "class A { java.util.List<String> a; }", "class A { java.util.List<Integer> a; }"),
                arguments("a caught exception",
                        "class A { void a() { try { System.gc(); } catch (IllegalStateException e) {} } }",
                        "class A { void a() { try { System.gc(); } catch (IllegalArgumentException e) {} } }"),
                arguments("a declared exception", "class A { void a() throws java.io.IOException {} }",
                        "class A { void a() throws Exception {} }"),
                arguments("a removed annotation", "class A { @Deprecated void a() {} }", "class A { void a() {} }"),
                arguments("the value of an annotation", "class A { @Deprecated(since = \"1\") void a() {} }",
                        "class A { @Deprecated(since = \"2\") void a() {} }"),
                arguments("an interface", "class A implements java.io.Serializable {}", "class A {}"),
                arguments("sealed classes", "sealed interface A { final class B implements A {} final class C implements A {} }",
                        "interface A { final class B implements A {} final class C implements A {} }"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource
    void otherCode(String change, String before, String after) throws IOException {
        assertThat(difference(before, after)).isEqualTo(Difference.CODE);
    }

    @Test
    void parameterNamesCountWhenTheClassHasThem() throws IOException {
        assertThat(difference("class A { void a(int x) {} }", "class A { void a(int y) {} }", "-parameters"))
                .isEqualTo(Difference.CODE);
    }

    @Test
    void namesTheMembersThatAreDifferent() throws IOException {
        ClassContent old = ClassContent.read(compile(
                "class A { int gone; int same() { return 1; } int other() { return 1; } int moved() { return 3; } }").get("A.class"));
        ClassContent now = ClassContent.read(compile(
                "class A { int moved() { return 3; } int same() { return 1; } int other() { return 2; } A(int x) {} }").get("A.class"));

        assertThat(old.differentMembers(now)).containsExactly("gone", "<init>", "other");
    }

    @Test
    void leavesOutNamesThatTheCompilerAdded() throws IOException {
        // java 8 reaches the private field of the other class through a method access$000
        ClassContent old = ClassContent.read(compile(
                "class A { private int x; class B { int b() { return x; } } }", "--release", "8").get("A.class"));
        ClassContent now = ClassContent.read(compile(
                "class A { private int x; class B { int b() { return 1; } } }", "--release", "8").get("A.class"));

        assertThat(old.differenceTo(now)).isEqualTo(Difference.CODE);
        assertThat(old.differentMembers(now)).isEmpty();
    }

    @Test
    void knowsItsNameAndItsFile() throws IOException {
        ClassContent nested = ClassContent.read(
                compile("package com.example; class A { class B {} }", "-g:source").get("A$B.class"));

        assertThat(nested.name()).isEqualTo("com.example.A$B");
        assertThat(nested.sourcePath()).isEqualTo("com/example/A.java");
        assertThat(ClassContent.read(compile("class A {}", "-g:none").get("A.class")).sourcePath()).isNull();
    }

    @Test
    void findsTheTypesThatAreMentioned() throws IOException {
        ClassContent content = ClassContent.read(compile(
                "class A { java.util.List<java.io.File> a; Object b() { return new java.util.ArrayList<>(); } }").get("A.class"));

        assertThat(List.of("java.util.List", "java.io.File", "java.util.ArrayList", "java.lang.Object"))
                .allMatch(content::mentions);
        assertThat(List.of("java.util.ArrayLis", "util.List", "java.util", "java.util.Map", "ava.io.File"))
                .noneMatch(content::mentions);
    }

    // everything a class file can have, as far as java 17 writes it
    private static final String EVERYTHING = String.join("\n",
            "import java.io.*; import java.lang.annotation.*; import java.util.*; import java.util.function.*;",
            "@A.Note(value = 7, name = \"n\", kind = A.Kind.TWO, type = String.class, nested = @Deprecated, list = {1, 2})",
            "public abstract class A<T extends Number & Comparable<T>> implements Serializable, Comparable<A<T>> {",
            "  @Retention(RetentionPolicy.RUNTIME) @interface Note { int value(); String name() default \"x\";",
            "    Kind kind() default Kind.ONE; Class<?> type() default Object.class; Deprecated nested() default @Deprecated;",
            "    int[] list() default {}; byte b() default 1; char c() default 'c'; double d() default 1; float f() default 1;",
            "    long j() default 1; short s() default 1; boolean z() default true; }",
            "  @Target({ElementType.TYPE_USE, ElementType.TYPE_PARAMETER}) @interface Here {}",
            "  @Target({ElementType.TYPE_USE, ElementType.TYPE_PARAMETER}) @Retention(RetentionPolicy.RUNTIME) @interface There {}",
            "  enum Kind { ONE, TWO { int size() { return 2; } }; int size() { return 1; } }",
            "  record Pair<@Here X>(@Deprecated X first, List<@Here String> second) {}",
            "  sealed interface Shape permits Circle, Square {} record Circle(int r) implements Shape {}",
            "  static final class Square implements Shape {}",
            "  static final long serialVersionUID = 1L; static final String TEXT = \"t\\n\\u0000\\uD83D\"; static final double D = 1.5;",
            "  protected volatile @Here Map<@Here String, @There ?  extends List<@Here int @There []>> map; transient float f = 2.5f;",
            "  <@Here S extends @Here Object> S typed(@Note(1) S a, @Here S b) throws @Here IOException, RuntimeException { return a; }",
            "  int loops(int x) { for (int i = 0; i < x; i++) { if (i % 3 == 0) continue; x += i; } while (x > 1000000) x -= 70000; return x; }",
            "  long numbers(long a, double b, float c) { return (long) (a * 3L + b / 2.25 - c * 1.75f + Integer.MAX_VALUE); }",
            "  int dense(int x) { switch (x) { case 1: return 5; case 2: return 6; case 4: return 7; default: return 8; } }",
            "  int sparse(String s) { switch (s) { case \"a\": return 1; case \"hello\": return 2; default: return 3; } }",
            "  int kinds(Kind k) { return switch (k) { case ONE -> 1; case TWO -> 2; }; }",
            "  int[][][] arrays(int n) { int[][][] a = new int[n][n][]; String[] s = {\"x\"}; char[] c = new char[n]; return a; }",
            "  void types(Object o) { @Here String s = (@Here String) o; if (o instanceof @Here String t) s = t; Object n = new @Here ArrayList<@Here String>();",
            "    Supplier<Object> m = @Here Object::new; Function<Object, String> f = @Here Object::toString; this.<@Here Integer>typed2(1);",
            "    try (@Here InputStream in = null; Reader r = null) { r.read(); } catch (@Here IOException | IllegalStateException e) { e.printStackTrace(); } finally { s = null; } }",
            "  <V> V typed2(V v) { return v; }",
            "  synchronized Runnable lambdas(int x) { synchronized (this) { assert x > 1 : \"no\"; Runnable r = () -> { Runnable q = () -> loops(x); q.run(); };",
            "    Comparator<String> c = (Comparator<String> & Serializable) (a, b) -> a.length() - b.length(); return r; } }",
            "  Object local() { class Local { int v = loops(1); } return new Object() { public String toString() { return \"\" + new Local().v + map; } }; }",
            "  native void outside(); abstract strictfp class Inner { abstract int a(); }",
            "}");

    @Test
    void understandsEverythingInAClassFile() throws IOException {
        for (String release : List.of("17", String.valueOf(Runtime.version().feature()))) {
            Map<String, byte[]> classes = compile(EVERYTHING, "--release", release, "-g", "-parameters", "-Xlint:none");
            Map<String, byte[]> again = compile("// one line more\n" + EVERYTHING, "--release", release, "-g", "-parameters");

            assertThat(classes).hasSizeGreaterThan(12);
            classes.forEach((name, bytes) -> assertThat(ClassContent.read(bytes).differenceTo(ClassContent.read(again.get(name))))
                    .as(name).isEqualTo(Difference.NONE));
        }
    }

    @Test
    void noticesEveryByteThatChanges() throws IOException {
        Map<String, byte[]> classes = compile(EVERYTHING, "--release", "17", "-g:none", "-parameters", "-Xlint:none");
        // the names of lambdas and the space in front of a switch are left out on purpose, so these two have to wait
        classes.keySet().removeIf(name -> name.equals("A.class") || name.equals("A$1.class"));
        assertThat(classes).hasSizeGreaterThan(10);

        List<String> missed = new ArrayList<>();
        for (Map.Entry<String, byte[]> entry : classes.entrySet()) {
            byte[] bytes = entry.getValue();
            ClassContent content = ClassContent.read(bytes);
            for (int i = 0; i < bytes.length; i++) {
                byte before = bytes[i];
                for (int change : new int[]{1, 2, 16, 128}) {
                    bytes[i] = (byte) (before ^ change);
                    if (isSame(content, bytes)) missed.add(entry.getKey() + " at " + i + " with " + change);
                }
                bytes[i] = before;
            }
        }
        assertThat(missed).isEmpty();
    }

    private static boolean isSame(ClassContent content, byte[] bytes) {
        try {
            return content.differenceTo(ClassContent.read(bytes)) == Difference.NONE;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    @Test
    void theLengthOfAnInstructionDoesNotMatter() throws IOException {
        // more than 255 constants need longer instructions, more than 255 variables too
        String constants = IntStream.range(0, 300).mapToObj(i -> "s = \"text" + i + "\";").collect(Collectors.joining());
        String variables = IntStream.range(0, 300).mapToObj(i -> "int v" + i + " = x + " + i + ";").collect(Collectors.joining());
        String first = "int a(int x) { " + variables + " v299 += 1000; v298++; return v299 + v298; } ";
        String second = "String b(String s) { " + constants + " return s; } ";

        assertThat(difference("class A { " + first + second + "}", "class A { " + second + first + "}"))
                .isEqualTo(Difference.ORDER);
        assertThat(difference("class A { " + first + "}", "class A { " + first.replace("+= 1000", "+= 1001") + "}"))
                .isEqualTo(Difference.CODE);
    }

    @Test
    void jumpsOverMoreCodeThanAShortCanSay() throws IOException {
        String body = "int a(int x) { while (x > 0) { " + "x = x * 31 + 12345; ".repeat(6000) + "} return x; }";

        assertThat(difference("class A { " + body + " }", "class A { // long\n" + body + " }")).isEqualTo(Difference.NONE);
        assertThat(difference("class A { " + body + " }", "class A { " + body.replace("x > 0", "x > 1") + " }"))
                .isEqualTo(Difference.CODE);
    }

    @Test
    void refusesWhatItDoesNotKnow() throws IOException {
        byte[] good = compile("class A { int a() { return 1; } }").get("A.class");

        assertThatThrownBy(() -> ClassContent.read("text".getBytes())).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("not a class file");
        for (int length = 0; length < good.length; length++) {
            byte[] part = Arrays.copyOf(good, length);
            assertThatThrownBy(() -> ClassContent.read(part)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> ClassContent.read(Arrays.copyOf(good, good.length + 1)))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("something behind the end of the class");

        // the same class with an attribute that a later java could bring
        String text = new String(good, StandardCharsets.ISO_8859_1);
        assertThat(text).contains("Code");
        byte[] unknown = text.replace("Code", "Cold").getBytes(StandardCharsets.ISO_8859_1);
        assertThatThrownBy(() -> ClassContent.read(unknown)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("unknown attribute Cold");
    }
}
