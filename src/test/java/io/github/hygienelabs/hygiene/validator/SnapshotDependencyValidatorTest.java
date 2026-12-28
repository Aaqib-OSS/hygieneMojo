package io.github.hygienelabs.hygiene.validator;

import io.github.hygienelabs.hygiene.model.Finding;
import io.github.hygienelabs.hygiene.model.FindingLocation;
import io.github.hygienelabs.hygiene.model.Severity;
import io.github.hygienelabs.hygiene.model.ValidationContext;
import org.apache.maven.model.Build;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginManagement;
import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static io.github.hygienelabs.hygiene.TestProjects.context;
import static io.github.hygienelabs.hygiene.TestProjects.dependency;
import static io.github.hygienelabs.hygiene.TestProjects.locationIn;
import static io.github.hygienelabs.hygiene.TestProjects.project;
import static org.assertj.core.api.Assertions.assertThat;

class SnapshotDependencyValidatorTest {

    @TempDir
    Path root;

    private final SnapshotDependencyValidator validator = new SnapshotDependencyValidator();

    private List<Finding> run(Dependency... deps) {
        MavenProject project = project(root);
        for (Dependency d : deps) project.getModel().addDependency(d);
        return validator.validate(context(project));
    }

    @Test
    void noDependenciesNoFindings() {
        assertThat(run()).isEmpty();
    }

    @Test
    void releaseDependenciesPass() {
        assertThat(run(
                dependency("org.slf4j", "slf4j-api", "2.0.16"),
                dependency("com.google.guava", "guava", "33.0.0-jre")
        )).isEmpty();
    }

    @Test
    void snapshotDependencyIsError() {
        List<Finding> findings = run(dependency("com.example", "lib", "1.0.0-SNAPSHOT"));

        assertThat(findings).singleElement().satisfies(f -> {
            assertThat(f.severity()).isEqualTo(Severity.ERROR);
            assertThat(f.ruleId()).isEqualTo("HM-DEP-001");
            assertThat(f.message()).contains("com.example:lib:1.0.0-SNAPSHOT");
            assertThat(f.location()).isEqualTo(FindingLocation.file("pom.xml"));
        });
    }

    @Test
    void timestampedSnapshotDependencyIsError() {
        List<Finding> findings = run(dependency("com.example", "lib", "1.0.0-20251225.101112-3"));
        assertThat(findings).singleElement().satisfies(f -> {
            assertThat(f.severity()).isEqualTo(Severity.ERROR);
            assertThat(f.ruleId()).isEqualTo("HM-DEP-001");
            assertThat(f.message()).contains("com.example:lib:1.0.0-20251225.101112-3");
        });
    }

    @Test
    void everySnapshotIsReported() {
        assertThat(run(
                dependency("com.example", "a", "1.0-SNAPSHOT"),
                dependency("com.example", "b", "2.0"),
                dependency("com.example", "c", "3.0-SNAPSHOT")
        )).hasSize(2);
    }

    @Test
    void modulesOfTheSameBuildPass() {
        MavenProject sibling = project(root.resolve("ext"));
        sibling.setGroupId("com.example.ext");
        sibling.setArtifactId("ext");
        sibling.setVersion("2.0-SNAPSHOT");
        MavenProject project = project(root);
        project.getModel().addDependency(dependency("com.example.ext", "ext", "2.0-SNAPSHOT"));
        project.getModel().addDependency(dependency("com.example.ext", "ext", "1.9-SNAPSHOT"));

        assertThat(validator.validate(ValidationContext.builder()
                .project(project)
                .reactorProjects(List.of(project, sibling))
                .build())).singleElement()
                .satisfies(f -> assertThat(f.message()).contains("1.9-SNAPSHOT"));
    }

    @Test
    void siblingPassesWhenMavenRunsInsideOneModule() {
        MavenProject project = project(root);
        project.setVersion("1.1-SNAPSHOT");
        project.getModel().addDependency(dependency("com.example", "core", "1.1-SNAPSHOT"));
        project.getModel().addDependency(dependency("org.other", "lib", "1.1-SNAPSHOT"));

        assertThat(validator.validate(context(project))).singleElement()
                .satisfies(f -> assertThat(f.message()).contains("org.other:lib"));
    }

    @Test
    void nullVersionDoesNotCrash() {
        assertThat(run(dependency("com.example", "managed", null))).isEmpty();
    }

    @Test
    void snapshotInPluginDependencyIsReported() {
        MavenProject project = project(root);
        Build build = new Build();
        build.addPlugin(pluginWithDependency(dependency("com.example", "lib", "1.0-SNAPSHOT")));
        project.getModel().setBuild(build);
        assertThat(validator.validate(context(project))).singleElement()
                .satisfies(f -> {
                    assertThat(f.severity()).isEqualTo(Severity.ERROR);
                    assertThat(f.message()).contains(
                            "SNAPSHOT plugin dependency detected: com.example:lib:1.0-SNAPSHOT — SNAPSHOT versions produce non-reproducible builds.");
                });
    }

    @Test
    void snapshotInPluginManagementDependencyIsReported() {
        MavenProject project = project(root);
        Build build = new Build();
        PluginManagement management = new PluginManagement();
        management.addPlugin(pluginWithDependency(dependency("com.example", "lib", "1.0-SNAPSHOT")));
        build.setPluginManagement(management);
        project.getModel().setBuild(build);
        assertThat(validator.validate(context(project)))
                .extracting(Finding::message)
                .contains("SNAPSHOT plugin dependency detected: com.example:lib:1.0-SNAPSHOT — SNAPSHOT versions produce non-reproducible builds.");
    }

    @Test
    void releaseVersionInPluginDependencyIsNotReported() {
        MavenProject project = project(root);
        Build build = new Build();
        build.addPlugin(pluginWithDependency(dependency("com.example", "lib", "1.0")));
        project.getModel().setBuild(build);
        assertThat(validator.validate(context(project))).isEmpty();
    }

    private static Plugin pluginWithDependency(Dependency dependency) {
        Plugin plugin = new Plugin();
        plugin.setGroupId("org.apache.maven.plugins");
        plugin.setArtifactId("maven-surefire-plugin");
        plugin.setVersion("3.2.5");
        plugin.addDependency(dependency);
        return plugin;
    }

    @Test
    void usesPomLineWhenModelTracksLocations() {
        Dependency dep = dependency("com.example", "lib", "1.0.0-SNAPSHOT");
        dep.setLocation("version", locationIn(root.resolve("pom.xml"), 27));

        assertThat(run(dep)).singleElement()
                .satisfies(f -> assertThat(f.location()).isEqualTo(FindingLocation.at("pom.xml", 27)));
    }
}
