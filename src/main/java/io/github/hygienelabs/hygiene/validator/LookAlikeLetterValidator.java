package io.github.hygienelabs.hygiene.validator;

import io.github.hygienelabs.hygiene.model.Finding;
import io.github.hygienelabs.hygiene.model.FindingLocation;
import io.github.hygienelabs.hygiene.model.Severity;
import io.github.hygienelabs.hygiene.model.ValidationContext;

import java.lang.Character.UnicodeScript;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

// is<U+0410>dmin next to isAdmin: two names for the compiler, one for the reviewer
public final class LookAlikeLetterValidator implements HygieneValidator {

    static final String RULE_ID = "HM-SRC-007";

    private static final Set<String> SCANNED_EXTENSIONS = Set.of(".java");

    // the letters of a pair have the same position. only pairs that look the same in a usual font,
    // so the greek alpha and rho of a formula are not in here
    private static final Map<Integer, Integer> LATIN_TWINS = pairs(
            // cyrillic
            "\u0410\u0412\u0415\u0405\u0406\u0408\u041A\u041C\u041D\u041E\u0420\u0421\u0422\u0423\u0425\u04AE\u04C0\u051A\u051C"
                    + "\u0430\u0435\u043E\u0440\u0441\u0443\u0445\u0455\u0456\u0458\u04AF\u04BB\u04CF\u0501\u051B\u051D"
                    // greek
                    + "\u0391\u0392\u0395\u0396\u0397\u0399\u039A\u039C\u039D\u039F\u03A1\u03A4\u03A5\u03A7\u03F9"
                    + "\u03BD\u03BF\u03F2\u03F3",
            "ABESIJKMHOPCTYXYIQW"
                    + "aeopcyxsijyhldqw"
                    + "ABEZHIKMNOPTYXC"
                    + "vocj");

    private enum State { CODE, BLOCK_COMMENT, TEXT_BLOCK }

    @Override
    public ValidationScope scope() {
        return ValidationScope.ROOT_ONLY;
    }

    @Override
    public List<Finding> validate(ValidationContext context) {
        List<Finding> findings = new ArrayList<>();
        for (String path : RepositoryFiles.list(context)) {
            if (ValidatorFileUtils.hasExtension(ValidatorFileUtils.fileName(path), SCANNED_EXTENSIONS)) {
                scanFile(context, path, findings);
            }
        }
        return List.copyOf(findings);
    }

    private void scanFile(ValidationContext context, String path, List<Finding> findings) {
        List<String> lines = RepositoryFiles.readLines(context, path);
        if (lines.stream().noneMatch(LookAlikeLetterValidator::hasLookAlike)) return;

        State state = State.CODE;
        for (int i = 0; i < lines.size(); i++) {
            StringBuilder code = new StringBuilder();
            state = appendCode(lines.get(i), state, code);

            // the same name twice in a line is one problem
            Map<String, Set<Integer>> names = new LinkedHashMap<>();
            for (String name : names(code)) {
                Set<Integer> disguised = disguised(name);
                if (!disguised.isEmpty()) names.put(name, disguised);
            }
            for (Map.Entry<String, Set<Integer>> name : names.entrySet()) {
                findings.add(Finding.of(Severity.WARNING, getClass().getSimpleName(),
                        "Look-alike letters at " + path + ":" + (i + 1) + " — " + withCodes(name.getKey(), name.getValue())
                                + " has " + describe(name.getValue())
                                + ". In a review the name looks like another one.",
                        RULE_ID, FindingLocation.at(path, i + 1)));
            }
        }
    }

    private static boolean hasLookAlike(String line) {
        return line.chars().anyMatch(LATIN_TWINS::containsKey);
    }

    // the letters of a name that pass for latin ones. a word such as the russian "imya" in getImya has
    // letters that nobody takes for latin, so everybody sees that it is another alphabet
    private static Set<Integer> disguised(String name) {
        Set<Integer> disguised = new LinkedHashSet<>();
        if (name.codePoints().noneMatch(c -> UnicodeScript.of(c) == UnicodeScript.LATIN)) return disguised;

        List<Integer> word = new ArrayList<>();
        UnicodeScript script = UnicodeScript.COMMON;
        for (int c : name.codePoints().toArray()) {
            UnicodeScript current = UnicodeScript.of(c);
            if (current != script) {
                addIfDisguised(word, disguised);
                word.clear();
                script = current;
            }
            word.add(c);
        }
        addIfDisguised(word, disguised);
        return disguised;
    }

    private static void addIfDisguised(List<Integer> word, Set<Integer> disguised) {
        if (LATIN_TWINS.keySet().containsAll(word)) disguised.addAll(word);
    }

    private static List<String> names(CharSequence code) {
        List<String> names = new ArrayList<>();
        StringBuilder name = new StringBuilder();
        for (int c : code.codePoints().toArray()) {
            if (Character.isJavaIdentifierPart(c)) {
                name.appendCodePoint(c);
            } else if (!name.isEmpty()) {
                names.add(name.toString());
                name.setLength(0);
            }
        }
        if (!name.isEmpty()) names.add(name.toString());
        return names;
    }

    private static String withCodes(String name, Set<Integer> disguised) {
        return name.codePoints()
                .mapToObj(c -> disguised.contains(c) ? String.format("<U+%04X>", c) : Character.toString(c))
                .collect(Collectors.joining());
    }

    private static String describe(Set<Integer> disguised) {
        return disguised.stream()
                .map(c -> String.format("U+%04X %s, which looks like %c", c, Character.getName(c), LATIN_TWINS.get(c)))
                .collect(Collectors.joining(", and "));
    }

    // copies the line without its comments and texts and returns the state for the next line
    private static State appendCode(String line, State state, StringBuilder code) {
        int i = 0;
        while (i < line.length()) {
            char c = line.charAt(i);
            if (state == State.BLOCK_COMMENT) {
                int end = line.indexOf("*/", i);
                if (end < 0) return state;
                state = State.CODE;
                i = end + 2;
            } else if (state == State.TEXT_BLOCK) {
                if (line.startsWith("\"\"\"", i)) {
                    state = State.CODE;
                    i += 3;
                } else {
                    i += c == '\\' ? 2 : 1;
                }
            } else if (line.startsWith("//", i)) {
                return state;
            } else if (line.startsWith("/*", i)) {
                state = State.BLOCK_COMMENT;
                code.append(' ');
                i += 2;
            } else if (line.startsWith("\"\"\"", i)) {
                state = State.TEXT_BLOCK;
                code.append(' ');
                i += 3;
            } else if (c == '"' || c == '\'') {
                code.append(' ');
                i = endOfLiteral(line, i);
            } else {
                code.append(c);
                i++;
            }
        }
        return state;
    }

    private static int endOfLiteral(String line, int start) {
        char quote = line.charAt(start);
        int i = start + 1;
        while (i < line.length()) {
            if (line.charAt(i) == '\\') {
                i += 2;
            } else if (line.charAt(i++) == quote) {
                return i;
            }
        }
        return line.length();
    }

    private static Map<Integer, Integer> pairs(String letters, String latin) {
        Map<Integer, Integer> pairs = new LinkedHashMap<>();
        for (int i = 0; i < letters.length(); i++) pairs.put((int) letters.charAt(i), (int) latin.charAt(i));
        return Map.copyOf(pairs);
    }
}
