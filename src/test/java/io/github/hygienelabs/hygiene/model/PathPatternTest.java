package io.github.hygienelabs.hygiene.model;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class PathPatternTest {

    @ParameterizedTest
    @CsvSource(nullValues = "null", textBlock = """
            src/A.java,             src/A.java,                 true
            src/A.java,             src/B.java,                 false
            src/A.java,             null,                       false
            src/*.java,             src/A.java,                 true
            src/*.java,             src/gen/A.java,             false
            src/*.java,             null,                       false
            src/**/*.java,          src/A.java,                 true
            src/**/*.java,          src/gen/com/A.java,         true
            src/gen/**,             src/gen/com/A.java,         true
            src/A?.java,            src/A1.java,                true
            src/A?.java,            src/A/.java,                false
            *.example.com:443,      a.example.com:443,          true
            *.example.com:443,      a.example.com.evil.org:443, false
            *.example.com:443,      aXexampleXcom:443,          false
            """)
    void matches(String pattern, String path, boolean expected) {
        assertThat(PathPattern.matches(pattern, path)).isEqualTo(expected);
    }
}
