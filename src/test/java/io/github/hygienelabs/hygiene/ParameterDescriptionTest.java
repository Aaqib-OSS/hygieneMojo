package io.github.hygienelabs.hygiene;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class ParameterDescriptionTest {

    @Test
    void settingsAreDescribedInThePluginDescriptor() throws Exception {
        String descriptor =
                Files.readString(Path.of("target/classes/META-INF/maven/plugin.xml"));
        assertThat(descriptor).contains("<description>Skip all checks.</description>");
        assertThat(descriptor).doesNotContain("<description></description>");
    }
}
