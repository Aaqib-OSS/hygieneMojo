package io.github.hygienelabs.hygiene;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Plugin;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Properties;
import java.util.stream.Stream;

// the settings of the plugin, for code that gets no @Parameter from maven. in the same order as maven:
// the <configuration> of the plugin, then the command line, then the properties of the project
record PluginSettings(Xpp3Dom configuration, List<Properties> properties) {

    static PluginSettings of(MavenSession session, MavenProject project) {
        Plugin plugin = project.getPlugin(HygieneMojo.DEFAULT_PLUGIN_KEY);
        return new PluginSettings(
                plugin != null && plugin.getConfiguration() instanceof Xpp3Dom dom ? dom : null,
                List.of(session.getSystemProperties(), session.getUserProperties(), project.getProperties()));
    }

    String text(String name, String otherwise) {
        Xpp3Dom child = configuration == null ? null : configuration.getChild(name);
        if (child != null && child.getValue() != null) return child.getValue().strip();
        return properties.stream().map(p -> p.getProperty("hygiene." + name))
                .filter(Objects::nonNull).findFirst().orElse(otherwise);
    }

    boolean isOn(String name, boolean otherwise) {
        return Boolean.parseBoolean(text(name, String.valueOf(otherwise)));
    }

    // <disabledRules><rule>A</rule></disabledRules> or A,B
    List<String> list(String name) {
        Xpp3Dom child = configuration == null ? null : configuration.getChild(name);
        Stream<String> values = child != null && child.getChildCount() > 0
                ? Arrays.stream(child.getChildren()).map(Xpp3Dom::getValue).filter(Objects::nonNull)
                : Arrays.stream(text(name, "").split(","));
        return values.map(String::strip).filter(value -> !value.isEmpty()).toList();
    }
}
