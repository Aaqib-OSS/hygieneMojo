package io.github.hygienelabs.hygiene;

import io.github.hygienelabs.hygiene.model.Finding;
import io.github.hygienelabs.hygiene.model.PolicyProfile;
import io.github.hygienelabs.hygiene.model.ProfileOverrides;
import io.github.hygienelabs.hygiene.model.Severity;
import io.github.hygienelabs.hygiene.model.Waiver;
import io.github.hygienelabs.hygiene.validator.BuildAction;
import io.github.hygienelabs.hygiene.validator.BuildAction.Goal;
import io.github.hygienelabs.hygiene.validator.BuildAction.Kind;
import io.github.hygienelabs.hygiene.validator.BuildList;
import io.github.hygienelabs.hygiene.validator.BuildPlaces;
import io.github.hygienelabs.hygiene.validator.BuildRecording;
import io.github.hygienelabs.hygiene.validator.WorkTree;
import org.apache.maven.AbstractMavenLifecycleParticipant;
import org.apache.maven.MavenExecutionException;
import org.apache.maven.execution.ExecutionEvent;
import org.apache.maven.execution.ExecutionListener;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.logging.Logger;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Records what each plugin does during the build, and compares it with the list in the repository. Maven loads this
 * class from {@code META-INF/plexus/components.xml} when the plugin has {@code <extensions>true</extensions>}.
 */
public class BuildRecorder extends AbstractMavenLifecycleParticipant {

    // a text, because each module can load this class with a class loader of its own
    private static final String ACTIVE = "hygiene.buildRecorder";
    private static final String CLEAN = "org.apache.maven.plugins:maven-clean-plugin";

    // set by maven
    private Logger logger;

    public BuildRecorder() {}

    BuildRecorder(Logger logger) {
        this.logger = logger;
    }

    static boolean isActive(MavenSession session) {
        return session.getRequest().getData().containsKey(ACTIVE);
    }

    @Override
    public void afterProjectsRead(MavenSession session) throws MavenExecutionException {
        PluginSettings settings = settings(session);
        if (settings == null || isActive(session)) return;
        try {
            Build build = new Build(session, settings);
            session.getRequest().getData().put(ACTIVE, build);
            session.getRequest().setExecutionListener((ExecutionListener) Proxy.newProxyInstance(
                    BuildRecorder.class.getClassLoader(), new Class<?>[]{ExecutionListener.class}, build));
        } catch (IllegalArgumentException e) {
            throw new MavenExecutionException("HygieneMojo: invalid configuration: " + e.getMessage(), e);
        }
    }

    // for a build that ended without telling the listener
    @Override
    public void afterSessionEnd(MavenSession session) {
        if (session.getRequest().getData().get(ACTIVE) instanceof Build build) build.close();
    }

    // of the project maven was started from, or of the first module that wants a record. null when nobody does
    private static PluginSettings settings(MavenSession session) {
        return Stream.concat(Stream.of(session.getTopLevelProject()), session.getProjects().stream())
                .filter(Objects::nonNull)
                .map(project -> PluginSettings.of(session, project))
                .filter(settings -> settings.isOn("recordBuild", false) || settings.isOn("updateBuildList", false))
                .filter(settings -> !settings.isOn("skip", false))
                .findFirst().orElse(null);
    }

    // stands in front of maven's own listener. a proxy also passes on what a newer maven adds to the interface
    private final class Build implements InvocationHandler {

        private final PluginSettings settings;
        private final ExecutionListener listener;
        private final File root;
        private final PolicyProfile profile;
        private final List<Waiver> waivers;
        // null when there is none yet
        private final BuildList list;
        private WorkTree before;
        private BuildRecording recording;
        private boolean onlyCleaned = true;

        Build(MavenSession session, PluginSettings settings) {
            this.settings = settings;
            this.listener = session.getRequest().getExecutionListener();
            this.root = new File(session.getExecutionRootDirectory());
            this.profile = PolicyProfile.parse(settings.text("profile", null));
            this.waivers = HygieneMojo.readWaivers(
                    settings.text("waiverFile", HygieneMojo.DEFAULT_WAIVER_FILE), root);
            File file = new File(root, BuildList.FILE_NAME);
            this.list = file.isFile() ? BuildList.read(file) : null;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] arguments) throws Throwable {
            ExecutionEvent event = arguments != null && arguments.length == 1
                    && arguments[0] instanceof ExecutionEvent e ? e : null;
            // maven's own listener writes to the log, that shouldn't count for the plugin
            switch (method.getName()) {
                case "mojoSucceeded", "mojoFailed" -> goalEnded();
                // before the listener, it prints whether the build was successful
                case "sessionEnded" -> finish(event.getSession());
                default -> {}
            }
            Object result = passOn(method, arguments);
            switch (method.getName()) {
                case "sessionStarted" -> start();
                case "mojoStarted" -> goalStarted(event.getMojoExecution());
                default -> {}
            }
            return result;
        }

        private Object passOn(Method method, Object[] arguments) throws Throwable {
            if (listener == null) return null;
            try {
                return method.invoke(listener, arguments);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }

        // not earlier, an ide reads the projects without building them
        private void start() {
            before = WorkTree.of(root).orElse(null);
            try {
                recording = BuildRecording.start();
            } catch (RuntimeException | LinkageError e) {
                logger.warn("HygieneMojo: this build isn't recorded, " + System.getProperty("java.vm.name")
                        + " has no working Flight Recorder: " + e);
            }
        }

        private void goalStarted(MojoExecution goal) {
            if (recording == null) return;
            String plugin = goal.getGroupId() + ":" + goal.getArtifactId();
            if (!plugin.equals(CLEAN)) onlyCleaned = false;
            recording.goalStarted(new Goal(plugin, goal.getGoal()));
        }

        private void goalEnded() {
            if (recording != null) recording.goalEnded();
        }

        void close() {
            if (recording != null) recording.close();
            recording = null;
        }

        private void finish(MavenSession session) {
            if (recording == null) return;
            long begin = System.nanoTime();
            try {
                BuildPlaces places = places(session);
                List<BuildAction> recorded = withoutLogFile(recording.stop(places));
                if (!recording.isComplete()) {
                    logger.warn("HygieneMojo: this build did so much at once that a part of the record is missing");
                }
                List<BuildAction> all = Stream.concat(recorded.stream(), changedFiles(recorded, places)).toList();
                // mvn clean shouldn't leave a new target behind
                if (!onlyCleaned) writeRecord(all, session);
                compare(all, session);
                logger.debug("HygieneMojo: the record took " + (System.nanoTime() - begin) / 1_000_000 + " ms");
            } catch (IOException | RuntimeException e) {
                logger.warn("HygieneMojo: could not record what the plugins did in this build: " + e, e);
            } finally {
                close();
            }
        }

        private void compare(List<BuildAction> actions, MavenSession session) throws IOException {
            Set<String> repositories = Repositories.servers(session);
            List<BuildAction> count = actions.stream()
                    .filter(action -> action.kind() != Kind.SERVER || !repositories.contains(action.what())).toList();
            List<BuildAction> missing = (list == null ? new BuildList() : list).missing(count);
            boolean failed = session.getResult().hasExceptions();

            if (settings.isOn("updateBuildList", false)) {
                update(missing, failed);
            } else if (list == null) {
                if (!failed && !onlyCleaned) {
                    logger.info("HygieneMojo: there is no " + BuildList.FILE_NAME + " to compare with. Look at target/"
                            + BuildList.RECORD_NAME + ", and save it with -Dhygiene.updateBuildList=true");
                }
            } else {
                report(BuildList.findings(missing), session);
            }
        }

        private void update(List<BuildAction> missing, boolean failed) throws IOException {
            if (failed) {
                logger.warn("HygieneMojo: the build failed, so " + BuildList.FILE_NAME + " stays as it is");
                return;
            }
            if (list != null && missing.isEmpty()) {
                logger.info("HygieneMojo: nothing new for " + BuildList.FILE_NAME);
                return;
            }
            BuildList updated = list == null ? new BuildList() : list;
            updated.add(missing);
            write(root.toPath().resolve(BuildList.FILE_NAME), updated);
            logger.info("HygieneMojo: saved what the plugins do in " + BuildList.FILE_NAME
                    + ". Read the changes before you commit them");
        }

        private void report(List<Finding> missing, MavenSession session) {
            Set<String> disabled = settings.list("disabledRules").stream()
                    .map(id -> id.toUpperCase(Locale.ROOT)).collect(Collectors.toSet());
            List<Finding> findings = missing.stream().filter(f -> !disabled.contains(f.ruleId())).toList();
            findings = Waiver.apply(waivers, findings, LocalDate.now(ZoneOffset.UTC),
                    f -> f.location().filePath(), logger::info);
            findings = ProfileOverrides.apply(findings, profile);
            if (findings.isEmpty()) return;

            for (Finding f : findings) {
                switch (f.severity()) {
                    case INFO -> logger.info(f.toLogLine());
                    case WARNING -> logger.warn(f.toLogLine());
                    case ERROR -> logger.error(f.toLogLine());
                }
            }
            boolean fails = settings.isOn("failOnError", true) && has(findings, Severity.ERROR)
                    || settings.isOn("failOnWarning", false) && has(findings, Severity.WARNING);
            // a build that already failed keeps its own reason
            if (fails && !session.getResult().hasExceptions()) {
                session.getResult().addException(new MavenExecutionException("HygieneMojo: a plugin did something new."
                        + " If the lines with " + findings.get(0).ruleId() + " above are fine, run the build again with"
                        + " -Dhygiene.updateBuildList=true and commit " + BuildList.FILE_NAME, (File) null));
            }
        }

        private static boolean has(List<Finding> findings, Severity severity) {
            return findings.stream().anyMatch(f -> f.severity() == severity);
        }

        // with mvn -l build.log, what a plugin logs ends up in a file that maven has opened
        private static List<BuildAction> withoutLogFile(List<BuildAction> actions) {
            Set<String> maven = actions.stream()
                    .filter(action -> action.kind() == Kind.WRITE && action.goals().isEmpty())
                    .map(BuildAction::what).collect(Collectors.toSet());
            return actions.stream()
                    .filter(action -> action.kind() != Kind.WRITE || !maven.contains(action.what())
                            || action.goals().isEmpty())
                    .toList();
        }

        // what git sees and the recording doesn't have
        private Stream<BuildAction> changedFiles(List<BuildAction> recorded, BuildPlaces places) {
            WorkTree after = before == null ? null : WorkTree.of(root).orElse(null);
            if (after == null) return Stream.empty();

            Set<String> known = recorded.stream().filter(action -> action.kind() == Kind.WRITE)
                    .map(BuildAction::what).collect(Collectors.toSet());
            return after.changedSince(before).stream().flatMap(file -> places.written(file.toString())
                    .filter(name -> !known.contains(name))
                    .map(name -> new BuildAction(Kind.WRITE, name, goalsThatChanged(file), false)).stream());
        }

        // the goals that ran when the file got its content
        private List<Goal> goalsThatChanged(Path file) {
            try {
                BasicFileAttributes times = Files.readAttributes(file, BasicFileAttributes.class);
                // on windows, a copy has the time of the original, only its creation is new
                boolean copied = times.creationTime().compareTo(times.lastModifiedTime()) > 0;
                return recording.goalsThatWrote((copied ? times.creationTime() : times.lastModifiedTime()).toInstant());
            } catch (IOException e) {
                // it is deleted
                return List.of();
            }
        }

        private BuildPlaces places(MavenSession session) {
            List<File> notCounted = new ArrayList<>();
            for (MavenProject project : session.getAllProjects()) {
                notCounted.add(new File(project.getBuild().getDirectory()));
            }
            if (session.getLocalRepository() != null) {
                notCounted.add(new File(session.getLocalRepository().getBasedir()));
            }
            notCounted.add(new File(System.getProperty("java.io.tmpdir")));
            notCounted.add(new File("/tmp"));
            return new BuildPlaces(root, new File(System.getProperty("user.home")), notCounted);
        }

        private void writeRecord(List<BuildAction> actions, MavenSession session) throws IOException {
            Path directory = Path.of(session.getTopLevelProject().getBuild().getDirectory());
            Files.createDirectories(directory);
            write(directory.resolve(BuildList.RECORD_NAME), BuildList.of(actions));
        }

        private static void write(Path file, BuildList list) throws IOException {
            Files.writeString(file, list.toJson(), StandardCharsets.UTF_8);
        }
    }
}
