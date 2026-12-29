package io.github.hygienelabs.hygiene;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.maven.artifact.DefaultArtifact;
import org.apache.maven.artifact.handler.DefaultArtifactHandler;
import org.apache.maven.execution.DefaultMavenExecutionRequest;
import org.apache.maven.execution.DefaultMavenExecutionResult;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.lifecycle.LifecycleExecutor;
import org.apache.maven.lifecycle.MavenExecutionPlan;
import org.apache.maven.lifecycle.internal.ExecutionPlanItem;
import org.apache.maven.model.Build;
import org.apache.maven.model.Plugin;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugin.logging.SystemStreamLog;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.eclipse.aether.RepositorySystemSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static io.github.hygienelabs.hygiene.TestProjects.project;
import static io.github.hygienelabs.hygiene.TestProjects.write;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// plays the part of maven. src/it/compare has the real one
class CompareMojoTest {

    private static final String APP = "src/main/java/com/example/App.java";

    @TempDir
    Path root;

    private final List<String> log = new ArrayList<>();
    private final CompareMojo mojo = new CompareMojo();
    private MavenProject project;
    private Xpp3Dom compiler;

    @BeforeEach
    void setUp() throws Exception {
        project = module(root, "demo");
        compiler = new Xpp3Dom("configuration");
        setting("release", "17");
        setting("debug", "true");
        build(project);
        set("baselineBranch", "main");
        set("waiverFile", HygieneMojo.DEFAULT_WAIVER_FILE);
        set("lifecycle", lifecycle("maven-compiler-plugin"));
        mojo.setLog(new SystemStreamLog() {
            @Override
            public void info(CharSequence content) {
                log.add("[INFO] " + content);
            }

            @Override
            public void warn(CharSequence content) {
                log.add("[WARN] " + content);
            }
        });

        TestGit.init(root);
        write(root, ".gitignore", "target/\n");
        write(root, APP, app("1", "old"));
        write(root, "pom.xml", "<project/>");
        TestGit.commitAll(root);
        TestGit.git(root, "checkout", "-q", "-b", "change");
    }

    private static String app(String number, String comment) {
        return "package com.example;\n// " + comment + "\npublic class App {\n    public int number() { return "
                + number + "; }\n}\n";
    }

    private static MavenProject module(Path basedir, String name) {
        MavenProject module = project(basedir);
        module.setArtifactId(name);
        module.setBuild(new Build());
        module.getBuild().setDirectory(basedir.resolve("target").toString());
        module.getBuild().setOutputDirectory(basedir.resolve("target/classes").toString());
        module.addCompileSourceRoot(basedir.resolve("src/main/java").toString());
        module.setArtifacts(new LinkedHashSet<>());
        return module;
    }

    private void setting(String name, String value) {
        Xpp3Dom child = new Xpp3Dom(name);
        child.setValue(value);
        compiler.addChild(child);
    }

    @SuppressWarnings("deprecation")
    private void build(MavenProject... modules) throws Exception {
        MavenSession session = new MavenSession(null, (RepositorySystemSession) null,
                new DefaultMavenExecutionRequest(), new DefaultMavenExecutionResult());
        session.setProjects(List.of(modules));
        set("session", session);
        set("project", modules[0]);
    }

    private LifecycleExecutor lifecycle(String plugin) {
        Plugin used = new Plugin();
        used.setGroupId("org.apache.maven.plugins");
        used.setArtifactId(plugin);
        MojoExecution goal = new MojoExecution(used, "compile", "default-compile");
        goal.setConfiguration(compiler);
        MavenExecutionPlan plan = new MavenExecutionPlan(List.of(new ExecutionPlanItem(goal)), null);
        return (LifecycleExecutor) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{LifecycleExecutor.class}, (proxy, method, arguments) -> plan);
    }

    private void set(String name, Object value) throws Exception {
        Field field = CompareMojo.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(mojo, value);
    }

    // what mvn compile does
    private static void compile(MavenProject module) throws IOException {
        Path classes = Files.createDirectories(Path.of(module.getBuild().getOutputDirectory()));
        List<String> arguments = new ArrayList<>(List.of("--release", "17", "-g", "-d", classes.toString(), "-cp",
                String.join(java.io.File.pathSeparator, module.getArtifacts().stream()
                        .map(artifact -> artifact.getFile().toString()).toList())));
        try (Stream<Path> files = Files.walk(module.getBasedir().toPath().resolve("src/main/java"))) {
            files.filter(file -> file.toString().endsWith(".java")).map(Path::toString).forEach(arguments::add);
        }
        assertThat(ToolProvider.getSystemJavaCompiler().run(null, null, null, arguments.toArray(String[]::new))).isZero();
    }

    private JsonNode report() throws IOException {
        return new ObjectMapper().readTree(root.resolve("target/hygiene-compare.json").toFile());
    }

    @Test
    void aCommentLeavesTheCodeTheSame() throws Exception {
        write(root, APP, app("1", "new"));
        TestGit.commitAll(root);
        compile(project);

        mojo.execute();

        assertThat(log).containsExactly(
                "[INFO] HygieneMojo: compared 1 Java file with main, 1 class",
                "[INFO] The compiled code is the same",
                "[INFO] HygieneMojo: report written to " + root.resolve("target/hygiene-compare.json"));
        assertThat(report().get("same").asBoolean()).isTrue();
    }

    @Test
    void namesWhatChanged() throws Exception {
        write(root, APP, app("2", "new"));
        write(root, "src/main/java/com/example/Other.java", "package com.example; class Other { }");
        write(root, "src/main/java/com/example/Same.java", "package com.example; /* new */ class Same { }");
        write(root, "pom.xml", "<project><!-- new --></project>");
        write(root, "README.md", "new");
        TestGit.git(root, "add", "-A");
        compile(project);

        mojo.execute();

        assertThat(log).startsWith(
                "[INFO] HygieneMojo: compared 3 Java files with main, 3 classes",
                "[INFO] The compiled code is not the same:",
                "[INFO]   com.example.App: number",
                "[INFO]   com.example.Other (new)",
                "[INFO]   com.example.Same (new)",
                "[INFO] Not compared, because only the Java files of the program are: pom.xml, README.md");
        assertThat(report().get("same").asBoolean()).isFalse();
        assertThat(report().get("notCompared")).hasSize(2);
        assertThat(report().get("changed").get(0).get("file").asText()).isEqualTo(APP);
    }

    @Test
    void aRenamedClassIsAnOldOneAndANewOne() throws Exception {
        write(root, "src/main/java/com/example/Program.java", app("1", "old").replace("App", "Program"));
        Files.delete(root.resolve(APP));
        TestGit.commitAll(root);
        compile(project);

        mojo.execute();

        assertThat(log).contains("[INFO]   com.example.App (removed)", "[INFO]   com.example.Program (new)");
    }

    @Test
    void doesNotTrustClassesOfAnotherVersion() throws Exception {
        compile(project);
        write(root, APP, app("2", "new"));

        mojo.execute();

        assertThat(log).contains("[WARN] Can't tell for " + APP + ": the class in target/classes isn't the one that javac"
                + " makes of this file. Compile first, with the same Java version");
        assertThat(log).noneMatch(line -> line.contains("the same,") || line.endsWith("is the same"));
        assertThat(report().get("same").asBoolean()).isFalse();
    }

    @Test
    void nothingIsSaidWithoutAJavaFile() throws Exception {
        write(root, "README.md", "new");

        mojo.execute();

        assertThat(log).containsExactly("[INFO] HygieneMojo: no Java file of the project changed since main",
                "[INFO] Not compared, because only the Java files of the program are: README.md");
        assertThat(report().get("same").asBoolean()).isFalse();
    }

    @Test
    void saysWhenThereIsNothingToCompareWith() throws Exception {
        set("baselineBranch", "develop");
        mojo.execute();

        assertThat(log).singleElement().asString().startsWith("[WARN]").contains("develop");
        assertThat(root.resolve("target/hygiene-compare.json")).doesNotExist();
    }

    @Test
    void skips() throws Exception {
        set("skip", true);
        mojo.execute();

        assertThat(log).containsExactly("[INFO] HygieneMojo: skipping (hygiene.skip=true)");
    }

    @Test
    void docsThatChangeTheCodeAreAWarning() throws Exception {
        write(root, APP, app("2", "new"));
        TestGit.git(root, "add", "-A");
        TestGit.commit(root, "docs: explain the number");
        TestGit.commit(root, "style(app)!: sort");
        compile(project);

        mojo.execute();
        assertThat(log).last().isEqualTo("[WARN] [HM-SCM-002 CompareMojo] Every commit since main is docs or style,"
                + " but the compiled code of com.example.App changed");

        set("failOnWarning", true);
        assertThatThrownBy(mojo::execute).isInstanceOf(MojoFailureException.class).hasMessageContaining("for example fix");

        set("disabledRules", List.of("hm-scm-002"));
        mojo.execute();
    }

    @Test
    void aWaiverAcceptsTheWarningUntilItExpires() throws Exception {
        set("failOnWarning", true);
        write(root, APP, app("2", "new"));
        TestGit.git(root, "add", "-A");
        TestGit.commit(root, "docs: explain the number");
        compile(project);
        write(root, "hygiene-waivers.json", waiver("2999-12-31"));

        mojo.execute();
        assertThat(log).last().asString()
                .startsWith("[INFO] HygieneMojo: waived until 2999-12-31 (agreed in the review): [HM-SCM-002");

        write(root, "hygiene-waivers.json", waiver("2020-01-01"));
        assertThatThrownBy(mojo::execute).isInstanceOf(MojoFailureException.class);
        assertThat(log).last().asString().endsWith("(the waiver for this expired on 2020-01-01: agreed in the review)");

        write(root, "hygiene-waivers.json", "{}");
        assertThatThrownBy(mojo::execute).isInstanceOf(MojoExecutionException.class)
                .hasMessageContaining("hygiene-waivers.json needs a \"waivers\" list");
    }

    private static String waiver(String expires) {
        return """
                {"waivers": [{"ruleId": "HM-SCM-002", "file": "%s", "reason": "agreed in the review", "expires": "%s"}]}
                """.formatted(APP, expires);
    }

    @Test
    void theProjectCanBeInAFolderOfTheRepository() throws Exception {
        MavenProject service = module(root.resolve("service"), "service");
        build(service);
        write(root, "service/" + APP, app("1", "old"));
        TestGit.git(root, "checkout", "-q", "main");
        TestGit.commitAll(root);
        TestGit.git(root, "checkout", "-q", "-B", "change");
        write(root, "service/" + APP, app("2", "new"));
        TestGit.git(root, "add", "-A");
        TestGit.commit(root, "docs: explain the number");
        compile(service);
        mojo.execute();
        assertThat(log).last().asString().contains("com.example.App changed");

        // as in the goal check, the path starts where maven was started
        write(root, "service/hygiene-waivers.json", waiver("2999-12-31"));
        mojo.execute();
        assertThat(log).last().asString().startsWith("[INFO] HygieneMojo: waived until");
    }

    @Test
    void otherCommitsAreNoWarning() throws Exception {
        set("failOnWarning", true);
        write(root, APP, app("2", "new"));
        TestGit.git(root, "add", "-A");
        TestGit.commit(root, "docs: explain the number");
        TestGit.commit(root, "fix: the number");
        compile(project);
        mojo.execute();

        assertThat(log).noneMatch(line -> line.contains("HM-SCM-002")).contains("[INFO]   com.example.App: number");
    }

    @Test
    void whatIsNotCommittedYetIsNoWarning() throws Exception {
        set("failOnWarning", true);
        TestGit.commit(root, "docs: nothing");
        write(root, APP, app("2", "new"));
        compile(project);
        mojo.execute();

        assertThat(log).noneMatch(line -> line.contains("HM-SCM-002")).contains("[INFO]   com.example.App: number");
    }

    @Test
    void aProjectWithoutTheCompilerPluginIsUnknown() throws Exception {
        set("lifecycle", lifecycle("other-compiler-plugin"));
        write(root, APP, app("1", "new"));
        compile(project);
        mojo.execute();

        assertThat(log).contains("[WARN] Can't tell for " + APP + ": the maven-compiler-plugin doesn't compile this project");
    }

    @Test
    void aSettingThatCannotBeReadIsUnknown() throws Exception {
        LifecycleExecutor broken = (LifecycleExecutor) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{LifecycleExecutor.class}, (proxy, method, arguments) -> {
                    throw new IllegalStateException("no plan");
                });
        set("lifecycle", broken);
        write(root, APP, app("1", "new"));
        compile(project);
        mojo.execute();

        assertThat(log).contains("[WARN] Can't tell for " + APP + ": can't read the settings of the compiler: no plan");
    }

    @Test
    void anotherModuleGetsTheOldVersionOfItsDependency() throws Exception {
        MavenProject library = module(root.resolve("library"), "library");
        MavenProject app = module(root.resolve("app"), "app");
        DefaultArtifact jar = new DefaultArtifact("com.example", "library", "1", "compile", "jar", null,
                new DefaultArtifactHandler("jar") {
                    @Override
                    public boolean isAddedToClasspath() {
                        return true;
                    }
                });
        jar.setFile(root.resolve("library/target/classes").toFile());
        app.setArtifacts(Set.of(jar));
        build(project, library, app);
        String user = "public class User { public static void main(String[] a) { new Library().print(1); } }";
        write(root, "library/src/main/java/Library.java", "public class Library { public void print(int x) { } }");
        write(root, "app/src/main/java/User.java", user);
        write(root, "app/src/main/java/Same.java", "class Same { }");
        TestGit.git(root, "checkout", "-q", "main");
        TestGit.commitAll(root);
        TestGit.git(root, "checkout", "-q", "-B", "change");

        // only a comment in User, but it calls another method now
        write(root, "library/src/main/java/Library.java", "public class Library { public void print(long x) { } }");
        write(root, "app/src/main/java/User.java", "// new\n" + user);
        write(root, "app/src/main/java/Same.java", "// new\nclass Same { }");
        compile(library);
        compile(app);
        mojo.execute();

        assertThat(log).startsWith("[INFO] HygieneMojo: compared 3 Java files with main, 3 classes",
                "[INFO] The compiled code is the same, except for:",
                "[INFO]   Library: print",
                "[INFO]   User: main");
    }

    @Test
    void shortensALongList() throws Exception {
        for (int i = 10; i < 23; i++) {
            write(root, "docs/page" + i + ".md", "new");
        }
        mojo.execute();

        assertThat(log).last().asString().endsWith("docs/page18.md, docs/page19.md and 3 more");
    }
}
