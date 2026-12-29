package io.github.hygienelabs.hygiene.model;

// patterns for paths, as in .gitignore
public final class PathPattern {

    private PathPattern() {}

    // a text without * or ? has to be the same, a pattern is matched against the whole path
    public static boolean matches(String pattern, String path) {
        if (pattern.indexOf('*') < 0 && pattern.indexOf('?') < 0) return pattern.equals(path);
        return path != null && path.matches(regex(pattern));
    }

    /**
     * Turns a path pattern into a regular expression: {@code *} matches within one folder, {@code **} across folders
     * and {@code ?} matches a single character that is not a slash. As in git, {@code **}{@code /} also matches when
     * there is no folder in between, so {@code src/**}{@code /*.java} covers {@code src/A.java} too.
     */
    private static String regex(String glob) {
        StringBuilder regex = new StringBuilder();
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            if (c == '*') {
                if (i + 1 < glob.length() && glob.charAt(i + 1) == '*') {
                    if (glob.startsWith("/", i + 2) && (i == 0 || glob.charAt(i - 1) == '/')) {
                        // like git, **/ also matches when there is no folder in between
                        regex.append("(?:.*/)?");
                        i += 2;
                    } else {
                        regex.append(".*");
                        i++;
                    }
                } else {
                    regex.append("[^/]*");
                }
            } else if (c == '?') {
                regex.append("[^/]");
            } else {
                if ("\\.[]{}()+-^$|".indexOf(c) >= 0) regex.append('\\');
                regex.append(c);
            }
        }
        return regex.toString();
    }
}
