package io.github.hygienelabs.hygiene;

import org.apache.maven.MavenExecutionException;
import org.apache.maven.artifact.repository.ArtifactRepository;
import org.apache.maven.artifact.repository.MavenArtifactRepository;
import org.apache.maven.artifact.repository.layout.DefaultRepositoryLayout;
import org.apache.maven.execution.AbstractExecutionListener;
import org.apache.maven.execution.DefaultMavenExecutionRequest;
import org.apache.maven.execution.DefaultMavenExecutionResult;
import org.apache.maven.execution.ExecutionEvent;
import org.apache.maven.execution.ExecutionListener;
import org.apache.maven.execution.MavenExecutionRequest;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Build;
import org.apache.maven.model.DeploymentRepository;
import org.apache.maven.model.DistributionManagement;
import org.apache.maven.model.Plugin;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.project.MavenProject;
import org.apache.maven.settings.Mirror;
import org.apache.maven.settings.Proxy;
import org.codehaus.plexus.logging.AbstractLogger;
import org.codehaus.plexus.logging.Logger;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.eclipse.aether.RepositorySystemSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import static io.github.hygienelabs.hygiene.TestProjects.project;
import static io.github.hygienelabs.hygiene.TestProjects.write;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// plays the part of maven. src/it/build-record has the real one
class BuildRecorderTest {

    private static final String WRITES = "[ERROR] [HM-BLD-003 BuildRecorder] example-maven-plugin:generate writes"
            + " src/A.java, which is not in hygiene-build.json";

    @TempDir
    Path root;

    private final List<String> log = new ArrayList<>();
    private final BuildRecorder recorder = new BuildRecorder(new ListLogger(log));
    private final List<String> maven = new ArrayList<>();
    private final Properties commandLine = new Properties();
    private MavenProject project;
    private MavenSession session;

    @BeforeEach
    void setUp() {
        project = project(root);
        project.getModel().setBuild(new Build());
        project.getBuild().setDirectory(root.resolve("target").toString());
        set("recordBuild", "true");
    }

    // maven copies the properties, so each change needs a new session
    private void set(String setting, String value) {
        commandLine.setProperty("hygiene." + setting, value);
        session = session(project);
    }

    @SuppressWarnings("deprecation")
    private MavenSession session(MavenProject... projects) {
        MavenExecutionRequest request = new DefaultMavenExecutionRequest()
                .setUserProperties(commandLine).setSystemProperties(new Properties()).setBaseDirectory(root.toFile())
                .setExecutionListener(new AbstractExecutionListener() {
                    @Override
                    public void mojoStarted(ExecutionEvent event) {
                        maven.add("mojoStarted");
                    }

                    @Override
                    public void sessionEnded(ExecutionEvent event) {
                        maven.add(event.getSession().getResult().hasExceptions() ? "BUILD FAILURE" : "BUILD SUCCESS");
                    }

                    @Override
                    public void projectSkipped(ExecutionEvent event) {
                        throw new IllegalStateException("from the listener");
                    }
                });
        MavenSession created = new MavenSession(null, (RepositorySystemSession) null, request,
                new DefaultMavenExecutionResult());
        created.setProjects(List.of(projects));
        created.setAllProjects(List.of(projects));
        return created;
    }

    private interface Goal {
        void run() throws IOException;
    }

    private void build(Goal goal) throws Exception {
        build("com.example", "example-maven-plugin", "generate", goal);
    }

    private void build(String groupId, String artifactId, String name, Goal goal) throws Exception {
        recorder.afterProjectsRead(session);
        ExecutionListener listener = session.getRequest().getExecutionListener();
        Plugin plugin = new Plugin();
        plugin.setGroupId(groupId);
        plugin.setArtifactId(artifactId);
        Event event = new Event(session, new MojoExecution(plugin, name, "default"));
        listener.sessionStarted(event);
        listener.mojoStarted(event);
        goal.run();
        if (session.getResult().hasExceptions()) {
            listener.mojoFailed(event);
        } else {
            listener.mojoSucceeded(event);
        }
        listener.sessionEnded(event);
        recorder.afterSessionEnd(session);
    }

    private void writeA() throws IOException {
        write(root, "src/A.java", "class A {}");
    }

    private String record() throws IOException {
        return Files.readString(root.resolve("target/hygiene-build-record.json"));
    }

    @Test
    void doesNothingWhenItIsOff() throws Exception {
        set("recordBuild", "false");
        ExecutionListener before = session.getRequest().getExecutionListener();

        build(this::writeA);

        assertThat(session.getRequest().getExecutionListener()).isSameAs(before);
        assertThat(BuildRecorder.isActive(session)).isFalse();
        assertThat(root.resolve("target")).doesNotExist();
        assertThat(log).isEmpty();
    }

    @Test
    void skipTurnsItOff() throws Exception {
        set("skip", "true");

        build(this::writeA);

        assertThat(root.resolve("target")).doesNotExist();
    }

    @Test
    void withoutAListItOnlyWritesTheRecord() throws Exception {
        build(this::writeA);

        assertThat(record()).contains("\"com.example:example-maven-plugin\"", "\"src/A.java\"");
        assertThat(log).singleElement().asString().startsWith("[INFO]").contains("there is no hygiene-build.json");
        assertThat(maven).containsExactly("mojoStarted", "BUILD SUCCESS");
        assertThat(BuildRecorder.isActive(session)).isTrue();
    }

    @Test
    void savesTheListAndComparesTheNextBuild() throws Exception {
        set("updateBuildList", "true");
        build(this::writeA);
        assertThat(Files.readString(root.resolve("hygiene-build.json"))).contains("\"src/A.java\"");
        assertThat(log).singleElement().asString().contains("saved what the plugins do");

        session = session(project);
        build(this::writeA);
        assertThat(log).last().asString().contains("nothing new for hygiene-build.json");

        commandLine.remove("hygiene.updateBuildList");
        session = session(project);
        build(this::writeA);
        assertThat(log).hasSize(2);
        assertThat(session.getResult().hasExceptions()).isFalse();
    }

    @Test
    void somethingNewFailsTheBuild() throws Exception {
        write(root, "hygiene-build.json", "{}");

        build(this::writeA);

        assertThat(log).containsExactly(WRITES);
        assertThat(maven).containsExactly("mojoStarted", "BUILD FAILURE");
        assertThat(session.getResult().getExceptions()).singleElement()
                .isInstanceOf(MavenExecutionException.class)
                .asString().contains("HM-BLD-003", "-Dhygiene.updateBuildList=true");
    }

    @Test
    void whatOnlyGitSeesIsAWarning() throws Exception {
        TestGit.init(root);
        write(root, "pom.xml", "<project/>");
        write(root, "gone.txt", "x");
        write(root, "hygiene-build.json", "{}");
        write(root, ".gitignore", "target/");
        TestGit.commitAll(root);

        build(() -> {
            Files.copy(root.resolve("pom.xml"), root.resolve("copied.xml"));
            Files.delete(root.resolve("gone.txt"));
        });

        assertThat(log).containsExactly(
                "[WARN] [HM-BLD-003 BuildRecorder] copied.xml was changed during the build, probably by"
                        + " example-maven-plugin:generate, and is not in hygiene-build.json",
                "[WARN] [HM-BLD-003 BuildRecorder] gone.txt was changed during the build and is not in hygiene-build.json");
        assertThat(session.getResult().hasExceptions()).isFalse();
    }

    @Test
    void aFailedBuildKeepsItsReasonAndTheList() throws Exception {
        write(root, "hygiene-build.json", "{}");
        session.getResult().addException(new IllegalStateException("tests failed"));

        build(this::writeA);

        assertThat(log).containsExactly(WRITES);
        assertThat(session.getResult().getExceptions()).hasSize(1);

        set("updateBuildList", "true");
        session.getResult().addException(new IllegalStateException("tests failed"));
        build(this::writeA);

        assertThat(log).last().asString().contains("the build failed, so hygiene-build.json stays as it is");
        assertThat(Files.readString(root.resolve("hygiene-build.json"))).isEqualTo("{}");
    }

    @ParameterizedTest
    @CsvSource({
            "failOnError,   false,        [ERROR], false",
            "profile,       RELAXED,      [WARN],  false",
            "profile,       SECURITY_ONLY,[ERROR], true",
            "disabledRules, hm-bld-003,   '',      false"})
    void followsTheOtherSettings(String setting, String value, String level, boolean fails) throws Exception {
        set(setting, value);
        write(root, "hygiene-build.json", "{}");

        build(this::writeA);

        assertThat(log).hasSize(level.isEmpty() ? 0 : 1).allMatch(line -> line.startsWith(level));
        assertThat(session.getResult().hasExceptions()).isEqualTo(fails);
    }

    @Test
    void warningsFailTheBuildOnlyWithFailOnWarning() throws Exception {
        set("failOnWarning", "true");
        set("profile", "RELAXED");
        write(root, "hygiene-build.json", "{}");

        build(this::writeA);

        assertThat(session.getResult().hasExceptions()).isTrue();
    }

    @Test
    void aWaiverAcceptsOneThing() throws Exception {
        write(root, "hygiene-build.json", "{}");
        write(root, "hygiene-waivers.json", """
                {"waivers": [{"ruleId": "HM-BLD-003", "match": "src/A.java", "reason": "moves soon", "expires": "2999-01-01"}]}
                """);

        build(() -> {
            writeA();
            write(root, "src/B.java", "class B {}");
        });

        assertThat(log).hasSize(2);
        assertThat(log.get(0)).startsWith("[INFO] HygieneMojo: waived until 2999-01-01 (moves soon)").contains("A.java");
        assertThat(log.get(1)).startsWith("[ERROR]").contains("B.java");
    }

    @Test
    void readsTheSettingsFromThePomOfAnyModule() throws Exception {
        commandLine.clear();
        MavenProject parent = project(root);
        parent.getModel().setBuild(new Build());
        parent.getBuild().setDirectory(root.resolve("target").toString());
        Xpp3Dom configuration = new Xpp3Dom("configuration");
        add(configuration, "recordBuild", "true");
        Xpp3Dom rules = new Xpp3Dom("disabledRules");
        add(rules, "rule", "HM-BLD-003");
        configuration.addChild(rules);
        Plugin plugin = new Plugin();
        plugin.setGroupId("io.github.hygienelabs");
        plugin.setArtifactId("hygiene-maven-plugin");
        plugin.setConfiguration(configuration);
        project.getBuild().addPlugin(plugin);
        write(root, "hygiene-build.json", "{}");
        session = session(parent, project);

        build(this::writeA);

        assertThat(record()).contains("src/A.java");
        assertThat(log).isEmpty();
    }

    private static void add(Xpp3Dom parent, String name, String value) {
        Xpp3Dom child = new Xpp3Dom(name);
        child.setValue(value);
        parent.addChild(child);
    }

    // mvn -l build.log: the lines of a plugin end up in a file of maven
    @Test
    void theLogFileOfMavenDoesNotCount() throws Exception {
        write(root, "hygiene-build.json", "{}");
        recorder.afterProjectsRead(session);
        ExecutionListener listener = session.getRequest().getExecutionListener();
        Event event = new Event(session, new MojoExecution(new Plugin(), "generate", "default"));
        listener.sessionStarted(event);
        write(root, "build.log", "Building shop");
        listener.mojoStarted(event);
        write(root, "build.log", "Generating");
        listener.mojoSucceeded(event);
        listener.sessionEnded(event);

        assertThat(log).isEmpty();
        assertThat(record()).contains("\"maven\"", "\"build.log\"");
    }

    @Test
    void cleanLeavesNoNewTarget() throws Exception {
        build("org.apache.maven.plugins", "maven-clean-plugin", "clean", () -> { });

        assertThat(root.resolve("target")).doesNotExist();
        assertThat(log).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"hygiene-build.json, could not read hygiene-build.json", "hygiene-waivers.json, could not read hygiene-waivers.json"})
    void aBrokenFileStopsTheBuildAtTheStart(String file, String message) throws Exception {
        write(root, file, "<<<<<<< HEAD");

        assertThatThrownBy(() -> recorder.afterProjectsRead(session)).isInstanceOf(MavenExecutionException.class)
                .hasMessageContaining("invalid configuration").hasMessageContaining(message);
    }

    // each module can load the extension with a class loader of its own
    @Test
    void aSecondRecorderStaysOut() throws Exception {
        recorder.afterProjectsRead(session);
        ExecutionListener first = session.getRequest().getExecutionListener();

        new BuildRecorder(new ListLogger(log)).afterProjectsRead(session);

        assertThat(session.getRequest().getExecutionListener()).isSameAs(first);
    }

    @Test
    void anIdeThatOnlyReadsTheProjectsIsFine() throws Exception {
        recorder.afterProjectsRead(session);
        recorder.afterSessionEnd(session);

        assertThat(root.resolve("target")).doesNotExist();
        assertThat(log).isEmpty();
    }

    @Test
    void passesOnWhatTheListenerThrows() throws Exception {
        recorder.afterProjectsRead(session);

        assertThatThrownBy(() -> session.getRequest().getExecutionListener().projectSkipped(new Event(session, null)))
                .isInstanceOf(IllegalStateException.class).hasMessage("from the listener");
    }

    @Test
    void worksWithoutAnotherListener() throws Exception {
        session.getRequest().setExecutionListener(null);

        assertThatCode(() -> build(this::writeA)).doesNotThrowAnyException();
        assertThat(record()).contains("src/A.java");
    }

    // a problem of the recorder is no reason to fail a build
    @Test
    void aRecordThatCannotBeWrittenIsAWarning() throws Exception {
        write(root, "target", "a file, not a directory");

        build(this::writeA);

        assertThat(log).singleElement().asString().startsWith("[WARN] HygieneMojo: could not record");
        assertThat(session.getResult().hasExceptions()).isFalse();
    }

    @Test
    void theServersOfTheBuildAreKnown() {
        MavenProject withRepositories = new MavenProject() {
            @Override
            public List<ArtifactRepository> getRemoteArtifactRepositories() {
                return List.of(repository("https://Repo.Example.com/maven2"),
                        repository("file:///home/me/repository"), repository("not an address"));
            }
        };
        DistributionManagement deploy = new DistributionManagement();
        deploy.setRepository(new DeploymentRepository());
        deploy.getRepository().setUrl("https://deploy.example.com/releases");
        withRepositories.getModel().setDistributionManagement(deploy);
        session = session(project, withRepositories);
        session.getRequest().addRemoteRepository(repository("http://nexus.example.com/"));
        session.getRequest().addPluginArtifactRepository(repository("https://plugins.example.com:8443/"));
        Mirror mirror = new Mirror();
        mirror.setUrl("https://mirror.example.com/all");
        session.getRequest().addMirror(mirror);
        Proxy proxy = new Proxy();
        proxy.setHost("Proxy.example.com");
        proxy.setPort(3128);
        session.getRequest().addProxy(proxy);

        assertThat(Repositories.servers(session)).containsExactlyInAnyOrder("repo.example.com:443",
                "deploy.example.com:443", "nexus.example.com:80", "plugins.example.com:8443", "mirror.example.com:443",
                "proxy.example.com:3128");
    }

    private static MavenArtifactRepository repository(String url) {
        return new MavenArtifactRepository("id", url, new DefaultRepositoryLayout(), null, null);
    }

    private record Event(MavenSession session, MojoExecution goal) implements ExecutionEvent {

        @Override
        public Type getType() {
            return null;
        }

        @Override
        public MavenSession getSession() {
            return session;
        }

        @Override
        public MavenProject getProject() {
            return session.getCurrentProject();
        }

        @Override
        public MojoExecution getMojoExecution() {
            return goal;
        }

        @Override
        public Exception getException() {
            return null;
        }
    }

    private static final class ListLogger extends AbstractLogger {

        private final List<String> lines;

        ListLogger(List<String> lines) {
            super(Logger.LEVEL_INFO, "test");
            this.lines = lines;
        }

        // like maven without -X
        @Override
        public void debug(String message, Throwable problem) {}

        @Override
        public void info(String message, Throwable problem) {
            lines.add("[INFO] " + message);
        }

        @Override
        public void warn(String message, Throwable problem) {
            lines.add("[WARN] " + message);
        }

        @Override
        public void error(String message, Throwable problem) {
            lines.add("[ERROR] " + message);
        }

        @Override
        public void fatalError(String message, Throwable problem) {
            lines.add("[FATAL] " + message);
        }

        @Override
        public Logger getChildLogger(String name) {
            return this;
        }
    }
}
