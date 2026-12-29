package io.github.hygienelabs.hygiene;

import org.apache.maven.model.Dependency;
import org.apache.maven.model.DependencyManagement;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.codehaus.plexus.util.xml.Xpp3DomBuilder;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.StringReader;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static io.github.hygienelabs.hygiene.TestProjects.dependency;
import static org.assertj.core.api.Assertions.assertThat;

class CompilerSettingsTest {

    private final Map<String, String> properties = new HashMap<>();

    private CompilerSettings settings(String configuration) throws Exception {
        Xpp3Dom dom = Xpp3DomBuilder.build(new StringReader("<configuration>" + configuration + "</configuration>"));
        // like maven: ${name} without a value is null, everything else stays
        return new CompilerSettings(dom, text -> text.startsWith("${")
                ? properties.get(text.substring(2, text.length() - 1)) : text);
    }

    private List<String> options(String configuration) throws Exception {
        return settings(configuration).options(List.of());
    }

    @Test
    void readsTheVersionOfJava() throws Exception {
        // the way maven completes the configuration with the defaults of the plugin
        String configuration = "<release>${maven.compiler.release}</release>"
                + "<source default-value='1.8'>${maven.compiler.source}</source><target default-value='1.8'/>"
                + "<debug default-value='true'>${maven.compiler.debug}</debug>";

        assertThat(options(configuration)).containsExactly("-source", "1.8", "-target", "1.8", "-g");
        properties.put("maven.compiler.source", "11");
        assertThat(options(configuration)).containsExactly("-source", "11", "-target", "1.8", "-g");
        properties.put("maven.compiler.release", "17");
        assertThat(options(configuration)).containsExactly("--release", "17", "-g");
    }

    @Test
    void readsHowMuchTheClassesTellADebugger() throws Exception {
        assertThat(options("")).containsExactly("-g:source,lines");
        assertThat(options("<debug>false</debug><debuglevel>lines</debuglevel>")).containsExactly("-g:source,lines");
        assertThat(options("<debug>true</debug><debuglevel>none</debuglevel>")).containsExactly("-g:source");
        assertThat(options("<debug>true</debug><debuglevel>lines,vars</debuglevel>")).containsExactly("-g:source,lines,vars");
        assertThat(options("<debug>true</debug><debuglevel>lines,source</debuglevel>")).containsExactly("-g:lines,source");
    }

    @Test
    void readsTheOtherOptions() throws Exception {
        assertThat(options("<encoding> UTF-8 </encoding><debug>true</debug><parameters>true</parameters>"
                + "<enablePreview>true</enablePreview><proc>none</proc>"
                + "<annotationProcessors><p>a.B</p><p>c.D</p></annotationProcessors>"
                + "<compilerArgument>-Aone=1</compilerArgument>"
                + "<compilerArgs><arg>--add-exports</arg><arg>java.base/sun.misc=ALL-UNNAMED</arg><arg/></compilerArgs>"))
                .containsExactly("-encoding", "UTF-8", "-g", "-parameters", "--enable-preview", "-proc:none",
                        "-processor", "a.B,c.D", "--add-exports", "java.base/sun.misc=ALL-UNNAMED", "-Aone=1");
        assertThat(settings("<debug>true</debug>").options(List.of(new File("a.jar"), new File("b.jar"))))
                .containsExactly("-g", "-processorpath", "a.jar" + File.pathSeparator + "b.jar");
    }

    @Test
    void leavesOutWhatOnlyWarns() throws Exception {
        assertThat(options("<debug>true</debug><compilerArgs><arg>-Werror</arg><arg>-Xlint:all</arg><arg>-Xdoclint:all</arg>"
                + "<arg>-verbose</arg><arg>-J-Xmx1g</arg><arg>-Xplugin:ErrorProne -XepAllErrorsAsWarnings</arg>"
                + "<arg>-Xplugin:Other</arg></compilerArgs>")).containsExactly("-g", "-Xplugin:Other");
    }

    @Test
    void readsTheAnnotationProcessors() throws Exception {
        MavenProject project = new MavenProject();
        DependencyManagement management = new DependencyManagement();
        Dependency managed = dependency("org.example", "managed", "3");
        management.addDependency(managed);
        project.getModel().setDependencyManagement(management);
        properties.put("version", "2");

        var processors = settings("<annotationProcessorPaths>"
                + "<path><groupId>org.example</groupId><artifactId>one</artifactId><version>${version}</version>"
                + "<exclusions><exclusion><groupId>org.other</groupId></exclusion></exclusions></path>"
                + "<path><groupId>org.example</groupId><artifactId>managed</artifactId><classifier>all</classifier></path>"
                + "</annotationProcessorPaths>").annotationProcessors(project);

        assertThat(processors).extracting(processor -> processor.getArtifact().toString())
                .containsExactly("org.example:one:jar:2", "org.example:managed:jar:all:3");
        assertThat(processors.get(0).getExclusions()).singleElement()
                .satisfies(exclusion -> assertThat(exclusion.getGroupId() + ":" + exclusion.getArtifactId()).isEqualTo("org.other:*"));
        assertThat(settings("").annotationProcessors(project)).isEmpty();
        assertThat(settings("").processorPath(null, null, project)).isEmpty();
    }
}
