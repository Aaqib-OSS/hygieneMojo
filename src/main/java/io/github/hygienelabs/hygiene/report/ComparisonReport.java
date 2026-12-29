package io.github.hygienelabs.hygiene.report;

import io.github.hygienelabs.hygiene.json.Json;
import io.github.hygienelabs.hygiene.validator.CodeComparison;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/** Writes what the goal {@code compare} found out, for other tools. */
public final class ComparisonReport {

    public static final String FILE_NAME = "hygiene-compare.json";

    private ComparisonReport() {}

    public static void write(Path file, String branch, String commit, CodeComparison comparison,
                             Collection<String> notCompared)
            throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        Files.writeString(file, toJson(branch, commit, comparison, notCompared));
    }

    static String toJson(String branch, String commit, CodeComparison comparison, Collection<String> notCompared) {
        List<String> changed = comparison.changed().stream().map(change -> "{\"name\": " + Json.quote(change.name())
                + ", \"file\": " + Json.quote(change.file())
                + ", \"kind\": " + Json.quote(change.kind().name().toLowerCase(Locale.ROOT))
                + ", \"members\": [" + change.members().stream().map(Json::quote).collect(Collectors.joining(", "))
                + "]}").toList();
        List<String> unknown = comparison.unknown().entrySet().stream().map(entry -> "{\"file\": "
                + Json.quote(entry.getKey()) + ", \"reason\": " + Json.quote(entry.getValue()) + "}").toList();
        return "{\n"
                + "  \"comparedWith\": {\"branch\": " + Json.quote(branch) + ", \"commit\": " + Json.quote(commit) + "},\n"
                + "  \"same\": " + comparison.isSame() + ",\n"
                + "  \"files\": " + comparison.files() + ",\n"
                + "  \"classes\": " + comparison.classes() + ",\n"
                + "  \"changed\": " + array(changed) + ",\n"
                + "  \"unknown\": " + array(unknown) + ",\n"
                + "  \"notCompared\": " + array(notCompared.stream().map(Json::quote).toList()) + "\n"
                + "}\n";
    }

    private static String array(List<String> values) {
        return values.isEmpty() ? "[]" : values.stream().collect(Collectors.joining(",\n    ", "[\n    ", "\n  ]"));
    }
}
