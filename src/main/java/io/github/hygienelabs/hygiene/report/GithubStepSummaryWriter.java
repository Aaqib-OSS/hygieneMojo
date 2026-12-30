package io.github.hygienelabs.hygiene.report;

import io.github.hygienelabs.hygiene.model.Finding;
import io.github.hygienelabs.hygiene.model.Severity;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

/** Appends the findings as a Markdown table to the GitHub Actions job summary. */
public final class GithubStepSummaryWriter {

    public static final int MAX_FINDINGS = 100;

    private GithubStepSummaryWriter() {}

    public static void append(Path summaryFile, List<Finding> findings) throws IOException {
        append(summaryFile, findings, findings);
    }

    /**
     * Appends {@code findings}, which are the new findings of one module, noting how many of
     * the {@code total} findings of the whole build are beyond the limit.
     */
    public static void append(Path summaryFile, List<Finding> findings, List<Finding> counted) throws IOException {
        List<Finding> fresh = findings;
        if (fresh.isEmpty()) {
            return;
        }
        StringBuilder out = new StringBuilder();
        out.append("\n## HygieneMojo findings\n\n");
        long errors = counted.stream().filter(f -> f.severity() == Severity.ERROR).count();
        long warnings = counted.stream().filter(f -> f.severity() == Severity.WARNING).count();
        out.append(errors).append(" error(s), ").append(warnings).append(" warning(s).\n\n");
        out.append("| Severity | Rule | File | Message |\n| --- | --- | --- | --- |\n");
        fresh.stream().limit(MAX_FINDINGS).forEach(f -> out.append(row(f)));
        if (counted.size() > MAX_FINDINGS) {
            out.append("\nAnd ")
                    .append(counted.size() - MAX_FINDINGS)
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
                + ruleCell(finding.ruleId())
                + " | "
                + escape(file)
                + " | "
                + escape(finding.message())
                + " |\n";
    }

    private static String ruleCell(String ruleId) {
        if (ruleId != null && SarifReportWriter.isBuiltInRule(ruleId)) {
            return "[" + escape(ruleId) + "](" + SarifReportWriter.RULE_PAGES + ruleId + ".md)";
        }
        return escape(ruleId);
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
