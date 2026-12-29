package io.github.hygienelabs.hygiene.validator;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// the names of the programs in a command. the arguments can hold a password, so they never leave this class
final class Programs {

    // surefire starts java with sh -c "cd ... && java ...". without a look inside, every plugin only starts sh
    private static final Set<String> SHELLS = Set.of("sh", "bash", "zsh", "dash", "ksh");
    private static final Pattern SHELL_SCRIPT = Pattern.compile("(?:-\\w+ +)*-\\w*c\\w* +(.+)", Pattern.DOTALL);
    private static final Pattern CMD_SCRIPT = Pattern.compile("(?:/\\w(?::\\w+)? +)*/[ck] +(.+)",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE);

    // these start nothing
    private static final Set<String> BUILTINS = Set.of("cd", "export", "set", "unset", "umask", "ulimit", "true",
            "false", ":", "echo", "printf", "exit", "wait", "test", "[", "pwd", "chdir", "pushd", "popd", "rem");
    // the program comes after these
    private static final Set<String> PREFIXES = Set.of("exec", "command", "env", "nohup", "time", "call");
    // what comes after these can be anything
    private static final Set<String> NOT_UNDERSTOOD = Set.of("if", "then", "else", "elif", "fi", "for", "while",
            "until", "do", "done", "case", "esac", "function", "select", "eval", "source", ".", "!", "[[", "trap");
    // an option, a variable, a group or a redirect instead of a name
    private static final Pattern UNCLEAR = Pattern.compile("^-|^$|[$`(){}<>%]");
    private static final Pattern ASSIGNMENT = Pattern.compile("[A-Za-z_]\\w*\\+?=.*", Pattern.DOTALL);

    // "$1" and "$@". the arguments behind such a script have no quotes in the recording, so "a;b" looks like a command
    private static final Pattern ARGUMENTS = Pattern.compile("\\$\\{?[@*\\d]");

    private static final int LONGEST_PATH = 1024;

    private Programs() {}

    // the recording has the command as one text, without the quotes around an argument
    static Set<String> in(String command) {
        String program = program(command.strip());
        String name = name(program);
        String arguments = command.strip().substring(program.length()).strip();

        boolean cmd = name.equals("cmd");
        Matcher script = (cmd ? CMD_SCRIPT : SHELL_SCRIPT).matcher(arguments);
        if ((cmd || SHELLS.contains(name)) && script.matches()) {
            Set<String> found = inScript(cmd ? withoutOuterQuotes(script.group(1)) : script.group(1), cmd);
            if (!found.isEmpty()) return found;
        }
        return Set.of(name);
    }

    // a path can have spaces, and nothing says where it ends
    private static String program(String command) {
        int first = command.indexOf(' ');
        if (first < 0) return command;
        if (command.lastIndexOf('/', first) >= 0 || command.lastIndexOf('\\', first) >= 0) {
            for (int end = first; end >= 0 && end < LONGEST_PATH; end = command.indexOf(' ', end + 1)) {
                if (new File(command.substring(0, end)).isFile()) return command.substring(0, end);
            }
        }
        return command.substring(0, first);
    }

    // empty when the script starts nothing, or when it is too difficult to say what it starts
    private static Set<String> inScript(String script, boolean cmd) {
        Set<String> programs = new TreeSet<>();
        if (!cmd && ARGUMENTS.matcher(script).find()) return programs;
        for (List<String> words : commands(script, cmd)) {
            int first = 0;
            while (first < words.size()
                    && (ASSIGNMENT.matcher(words.get(first)).matches() || PREFIXES.contains(words.get(first)))) {
                first++;
            }
            if (first == words.size()) continue;
            String word = words.get(first);
            String name = name(word);
            if (NOT_UNDERSTOOD.contains(word) || UNCLEAR.matcher(name).find() || isTextWithSpaces(word)) return Set.of();
            if (!BUILTINS.contains(cmd ? word.toLowerCase(Locale.ROOT) : word)) programs.add(name);
        }
        return programs;
    }

    // "curl --user me:password" in quotes isn't the name of a program, "/opt/jdk 21/bin/java" is
    private static boolean isTextWithSpaces(String word) {
        return word.chars().anyMatch(Character::isWhitespace) && !new File(word).isFile();
    }

    // splits a script at ; & | and line breaks that aren't in quotes. for cmd, a ; is only a space
    private static List<List<String>> commands(String script, boolean cmd) {
        List<List<String>> commands = new ArrayList<>();
        List<String> words = new ArrayList<>();
        StringBuilder word = new StringBuilder();
        boolean started = false;
        char quote = 0;
        for (int i = 0; i < script.length(); i++) {
            char c = script.charAt(i);
            if (quote != 0) {
                // a command can hide in "$(...)"
                if (quote == '"' && !cmd && (c == '`' || script.startsWith("$(", i))) return List.of();
                if (c == quote) {
                    quote = 0;
                } else {
                    word.append(c);
                }
            } else if (c == '"' || c == '\'' && !cmd) {
                quote = c;
                started = true;
            } else if (c == (cmd ? '^' : '\\') && i + 1 < script.length()) {
                word.append(script.charAt(++i));
                started = true;
            } else if (!cmd && (c == '`' || script.startsWith("$(", i) || script.startsWith("<(", i))) {
                return List.of();
            } else if ((cmd ? "|\n" : ";|\n").indexOf(c) >= 0 || c == '&' && !isRedirect(script, i)) {
                if (started) words.add(word.toString());
                commands.add(words);
                words = new ArrayList<>();
                word.setLength(0);
                started = false;
            } else if (Character.isWhitespace(c) || cmd && ",;=".indexOf(c) >= 0) {
                if (started) words.add(word.toString());
                word.setLength(0);
                started = false;
            } else {
                word.append(c);
                started = true;
            }
        }
        // a quote without an end
        if (quote != 0) return List.of();
        if (started) words.add(word.toString());
        commands.add(words);
        return commands;
    }

    // 2>&1 and &>file
    private static boolean isRedirect(String script, int ampersand) {
        return ampersand > 0 && script.charAt(ampersand - 1) == '>' || script.startsWith("&>", ampersand);
    }

    // cmd /c ""C:\Program Files\java.exe" -version", the outer ones belong to cmd
    private static String withoutOuterQuotes(String script) {
        boolean pair = script.length() > 1 && script.startsWith("\"") && script.endsWith("\"")
                && (script.startsWith("\"\"") || script.indexOf('"', 1) == script.length() - 1);
        return pair ? script.substring(1, script.length() - 1) : script;
    }

    // java for /usr/bin/java and for C:\Java\bin\JAVA.EXE, the place is different on every computer
    private static String name(String program) {
        String name = program.substring(Math.max(program.lastIndexOf('/'), program.lastIndexOf('\\')) + 1);
        String withoutEnding = name.replaceFirst("(?i)\\.(exe|cmd|bat|com)$", "");
        return withoutEnding.equals(name) ? name : withoutEnding.toLowerCase(Locale.ROOT);
    }
}
