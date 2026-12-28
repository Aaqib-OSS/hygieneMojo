package io.github.hygienelabs.hygiene;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.lifecycle.LifecycleExecutor;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.DependencyManagement;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.plugin.PluginParameterExpressionEvaluator;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.component.configurator.expression.ExpressionEvaluationException;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.eclipse.aether.RepositorySystem;
import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.artifact.DefaultArtifact;
import org.eclipse.aether.collection.CollectRequest;
import org.eclipse.aether.graph.Exclusion;
import org.eclipse.aether.resolution.ArtifactResult;
import org.eclipse.aether.resolution.DependencyRequest;
import org.eclipse.aether.resolution.DependencyResolutionException;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

// what the pom and the command line tell the compiler plugin, as options for javac
final class CompilerSettings {

    // javac plugins that only look at the code. others can change it
    private static final String ERROR_PRONE = "-Xplugin:ErrorProne";

    interface Evaluator {
        Object evaluate(String expression) throws ExpressionEvaluationException;
    }

    private final Xpp3Dom configuration;
    private final Evaluator evaluator;

    CompilerSettings(Xpp3Dom configuration, Evaluator evaluator) {
        this.configuration = configuration;
        this.evaluator = evaluator;
    }

    // empty when the project isn't compiled by the compiler plugin.
    // maven works out the plan of the build, so that defaults and properties are the same as there
    static Optional<CompilerSettings> of(LifecycleExecutor lifecycle, MavenSession session, MavenProject project)
            throws Exception {
        MavenSession own = session.clone();
        own.setCurrentProject(project);
        List<MojoExecution> goals = lifecycle.calculateExecutionPlan(own, "compile").getMojoExecutions().stream()
                .filter(goal -> goal.getArtifactId().equals("maven-compiler-plugin") && goal.getGoal().equals("compile"))
                .toList();
        // more than one is for example an additional one for newer java versions
        return goals.stream().filter(goal -> goal.getExecutionId().equals("default-compile")).findFirst()
                .or(() -> goals.stream().findFirst())
                .map(goal -> new CompilerSettings(goal.getConfiguration(),
                        new PluginParameterExpressionEvaluator(own, goal)::evaluate));
    }

    List<String> options(List<File> processorPath) throws ExpressionEvaluationException {
        List<String> options = new ArrayList<>();
        String release = text("release");
        if (release != null) {
            options.addAll(List.of("--release", release));
        } else {
            option(options, "-source", text("source"));
            option(options, "-target", text("target"));
        }
        option(options, "-encoding", text("encoding"));
        options.add(debug());
        if (isOn("parameters")) options.add("-parameters");
        if (isOn("enablePreview")) options.add("--enable-preview");

        String proc = text("proc");
        if (proc != null) options.add("-proc:" + proc);
        List<String> processors = texts("annotationProcessors");
        if (!processors.isEmpty()) options.addAll(List.of("-processor", String.join(",", processors)));
        if (!processorPath.isEmpty()) {
            options.addAll(List.of("-processorpath", processorPath.stream().map(File::getPath)
                    .collect(Collectors.joining(File.pathSeparator))));
        }
        Stream.concat(texts("compilerArgs").stream(), Stream.ofNullable(text("compilerArgument")))
                .filter(CompilerSettings::matters).forEach(options::add);
        return options;
    }

    // the build decided about warnings already, and nothing here prints them
    private static boolean matters(String argument) {
        return !argument.equals("-Werror") && !argument.equals("-verbose") && !argument.startsWith("-Xlint")
                && !argument.startsWith("-Xdoclint") && !argument.startsWith(ERROR_PRONE)
                // for a compiler that runs on its own
                && !argument.startsWith("-J");
    }

    // javac leaves out the local variables that are constants when it writes no names for them,
    // so this has to be the same as in the build. the name of the source file is always needed
    private String debug() throws ExpressionEvaluationException {
        String level = text("debuglevel");
        if (!isOn("debug")) return "-g:source,lines";
        if (level == null || level.equals("none")) return level == null ? "-g" : "-g:source";
        return level.contains("source") ? "-g:" + level : "-g:source," + level;
    }

    List<org.eclipse.aether.graph.Dependency> annotationProcessors(MavenProject project)
            throws ExpressionEvaluationException {
        List<org.eclipse.aether.graph.Dependency> processors = new ArrayList<>();
        for (Xpp3Dom path : children("annotationProcessorPaths")) {
            String groupId = child(path, "groupId", "");
            String artifactId = child(path, "artifactId", "");
            String version = child(path, "version", managedVersion(project, groupId, artifactId));
            Artifact artifact = new DefaultArtifact(groupId, artifactId, child(path, "classifier", ""),
                    child(path, "type", "jar"), version);
            List<Exclusion> exclusions = new ArrayList<>();
            Xpp3Dom excluded = path.getChild("exclusions");
            for (Xpp3Dom exclusion : excluded == null ? new Xpp3Dom[0] : excluded.getChildren()) {
                exclusions.add(new Exclusion(child(exclusion, "groupId", "*"), child(exclusion, "artifactId", "*"),
                        "*", "*"));
            }
            processors.add(new org.eclipse.aether.graph.Dependency(artifact, "runtime", false, exclusions));
        }
        return processors;
    }

    List<File> processorPath(RepositorySystem repositories, MavenSession session, MavenProject project)
            throws ExpressionEvaluationException, DependencyResolutionException {
        List<org.eclipse.aether.graph.Dependency> processors = annotationProcessors(project);
        if (processors.isEmpty()) return List.of();
        CollectRequest request = new CollectRequest(processors, List.of(), project.getRemoteProjectRepositories());
        return repositories.resolveDependencies(session.getRepositorySession(), new DependencyRequest(request, null))
                .getArtifactResults().stream()
                .map(ArtifactResult::getArtifact).map(Artifact::getFile).toList();
    }

    private static String managedVersion(MavenProject project, String groupId, String artifactId) {
        DependencyManagement management = project.getDependencyManagement();
        return Stream.concat(project.getDependencies().stream(),
                        management == null ? Stream.empty() : management.getDependencies().stream())
                .filter(dependency -> groupId.equals(dependency.getGroupId())
                        && artifactId.equals(dependency.getArtifactId()))
                .map(Dependency::getVersion).filter(Objects::nonNull).findFirst().orElse("");
    }

    private String child(Xpp3Dom parent, String name, String otherwise) throws ExpressionEvaluationException {
        Xpp3Dom child = parent.getChild(name);
        String value = child == null ? null : evaluate(child.getValue());
        return value == null ? otherwise : value;
    }

    private static void option(List<String> options, String name, String value) {
        if (value != null) options.addAll(List.of(name, value));
    }

    private boolean isOn(String name) throws ExpressionEvaluationException {
        return Boolean.parseBoolean(text(name));
    }

    private String text(String name) throws ExpressionEvaluationException {
        Xpp3Dom child = configuration.getChild(name);
        if (child == null) return null;
        String value = evaluate(child.getValue());
        return value != null ? value : evaluate(child.getAttribute("default-value"));
    }

    private List<String> texts(String name) throws ExpressionEvaluationException {
        List<String> texts = new ArrayList<>();
        for (Xpp3Dom child : children(name)) {
            String text = evaluate(child.getValue());
            if (text != null) texts.add(text);
        }
        return texts;
    }

    private List<Xpp3Dom> children(String name) {
        Xpp3Dom child = configuration.getChild(name);
        return child == null ? List.of() : Arrays.asList(child.getChildren());
    }

    // null when it has no value
    private String evaluate(String expression) throws ExpressionEvaluationException {
        Object value = expression == null ? null : evaluator.evaluate(expression.strip());
        return value == null || value.toString().isBlank() ? null : value.toString();
    }
}
