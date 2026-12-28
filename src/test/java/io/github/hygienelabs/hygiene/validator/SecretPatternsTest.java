package io.github.hygienelabs.hygiene.validator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class SecretPatternsTest {

    @Test
    void knownProviderTokenInCommentIsReported() {
        assertEquals("AWS access key ID", SecretPatterns.match("App.java",
                "// old key: AKIAZZZZZZZZZZZZZZZZ", "", false));
        assertEquals("GitHub token", SecretPatterns.match("app.yml",
                "# ghp_" + "A".repeat(36), "", false));
    }

    @Test
    void passwordAssignmentInCommentIsNotReported() {
        assertNull(SecretPatterns.match("App.java",
                "// the password is hunter2hunter2", "", false));
    }

    @Test
    void placeholderTokenInCommentIsNotReported() {
        assertNull(SecretPatterns.match("App.java",
                "// example: AKIAIOSFODNN7EXAMPLE", "", false));
    }
}
