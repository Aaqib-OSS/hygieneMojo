package io.github.hygienelabs.hygiene.validator;

import com.code_intelligence.jazzer.api.FuzzedDataProvider;
import com.code_intelligence.jazzer.junit.FuzzTest;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertTimeout;

// a class file that is damaged, or newer than this plugin, has to end as "can't tell"
class ClassContentFuzzTest {

    private static final Duration LIMIT = Duration.ofSeconds(2);

    // has lambdas, a switch, records and annotations
    private final byte[] original;

    ClassContentFuzzTest() throws IOException {
        try (InputStream in = AgentConfigValidator.class.getResourceAsStream("AgentConfigValidator.class")) {
            original = in.readAllBytes();
        }
    }

    @FuzzTest(maxDuration = "2m")
    void readsAnyClassFile(FuzzedDataProvider data) {
        byte[] bytes = original.clone();
        for (int changes = data.consumeInt(1, 10); changes > 0; changes--) {
            bytes[data.consumeInt(0, bytes.length - 1)] = data.consumeByte();
        }
        assertTimeout(LIMIT, () -> read(bytes));
    }

    @FuzzTest(maxDuration = "2m")
    void readsAnyBytes(FuzzedDataProvider data) {
        byte[] bytes = data.consumeRemainingAsBytes();
        assertTimeout(LIMIT, () -> read(bytes));
    }

    private void read(byte[] bytes) {
        try {
            ClassContent.read(bytes).differenceTo(ClassContent.read(original));
        } catch (IllegalArgumentException e) {
            // the answer for a file that it doesn't understand
        }
    }
}
