package io.github.hygienelabs.hygiene.report;

import io.github.hygienelabs.hygiene.model.Finding;
import io.github.hygienelabs.hygiene.model.Severity;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Appends the findings as a Markdown table to the GitHub Actions job summary. */
public final class GithubStepSummaryWriter {

    static final int MAX_FINDINGS = 100;

    private static final Set<Finding> WRITTEN = new HashSet<>();

    private GithubStepSummaryWriter() {}

    public static void append(Path summaryFile, List<Finding> findings) throws IOException {
        List<Finding> fresh = findings.stream().filter(WRITTEN::add).toList();
        if (fresh.isEmpty()) {
            return;
        }
        StringBuilder out = new StringBuilder();
        out.append("\n## HygieneMojo findings\n\n");
        long errors = fresh.stream().filter(f -> f.severity() == Severity.ERROR).count();
        long warnings = fresh.stream().filter(f -> f.severity() == Severity.WARNING).count();
        out.append(errors).append(" error(s), ").append(warnings).append(" warning(s).\n\n");
        out.append("| Severity | Rule | File | Message |\n| --- | --- | --- | --- |\n");
        fresh.stream().limit(MAX_FINDINGS).forEach(f -> out.append(row(f)));
        if (fresh.size() > MAX_FINDINGS) {
            out.append("\nAnd ")
                    .append(fresh.size() - MAX_FINDINGS)
                    .append(" more finding(s), see the build log.\n");
        }
        Files.writeString(
                summaryFile, out.toString(), StandardCharsets.UTF_8, StandardOpenOption.APPEND);
    }

    private static String row(Finding finding) {
        String file = finding.location() == null ? "" : finding.location().filePath();
        if (finding.location() != null && finding.location().startLine() > 0) {
            file += ":" + finding.location().startLine();
        }
        return "| "
                + escape(finding.severity().name())
                + " | "
                + escape(finding.ruleId())
                + " | "
                + escape(file)
                + " | "
                + escape(finding.message())
                + " |\n";
    }

    private static String escape(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("|", "\\|")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replaceAll("\\s*\\R\\s*", " ");
    }
}
