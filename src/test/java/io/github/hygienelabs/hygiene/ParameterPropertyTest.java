package io.github.hygienelabs.hygiene;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ParameterPropertyTest {

    @Test
    void listSettingsCanBeSetFromTheCommandLine() throws Exception {
        String descriptor =
                Files.readString(Path.of("target/classes/META-INF/maven/plugin.xml"));
        List<String> settings =
                List.of(
                        "additionalScannedExtensions",
                        "additionalSensitiveFilenames",
                        "additionalSensitiveExtensions",
                        "readmeCandidates",
                        "licenseCandidates",
                        "additionalSkipDirectories",
                        "additionalRequiredGitignorePatterns",
                        "allowedCommitTypes",
                        "allowedLicenses",
                        "deniedLicenses");
        for (String setting : settings) {
            assertThat(descriptor).contains("${hygiene." + setting + "}");
        }
    }
}
