package io.github.hygienelabs.hygiene.validator;

import io.github.hygienelabs.hygiene.json.Json;
import io.github.hygienelabs.hygiene.json.JsonReader;
import io.github.hygienelabs.hygiene.model.Finding;
import io.github.hygienelabs.hygiene.model.FindingLocation;
import io.github.hygienelabs.hygiene.model.PathPattern;
import io.github.hygienelabs.hygiene.model.Severity;
import io.github.hygienelabs.hygiene.validator.BuildAction.Goal;
import io.github.hygienelabs.hygiene.validator.BuildAction.Kind;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** What each plugin does in the build. The list in the repository, and the record of one build, look the same. */
public final class BuildList {

    public static final String FILE_NAME = "hygiene-build.json";
    public static final String RECORD_NAME = "hygiene-build-record.json";
    static final String RULE_ID = "HM-BLD-003";

    private static final String VALIDATOR = "BuildRecorder";
    // no plugin, but part of the record
    private static final String MAVEN = "maven";
    // a changed file that only git noticed, at a time when no plugin ran
    private static final String UNKNOWN = "unknown";
    // with more new files than this in one folder, the folder is listed instead
    private static final int MANY = 10;

    private final Map<String, Map<Kind, Set<String>>> plugins = new TreeMap<>();

    public static BuildList of(List<BuildAction> actions) {
        BuildList list = new BuildList();
        list.add(actions);
        return list;
    }

    // throws IllegalArgumentException when a part of the list could be misunderstood
    public static BuildList read(File file) {
        Map<String, Object> root;
        try {
            root = JsonReader.parseObject(Files.readString(file.toPath()));
        } catch (IOException | IllegalStateException e) {
            throw new IllegalArgumentException("could not read " + file.getName() + ": " + e.getMessage(), e);
        }
        BuildList list = new BuildList();
        root.forEach((plugin, actions) -> {
            String where = "'" + plugin + "' in " + file.getName();
            if (!(actions instanceof Map<?, ?> kinds)) throw new IllegalArgumentException(where + " is not an object");
            kinds.forEach((key, entries) -> {
                Kind kind = Arrays.stream(Kind.values()).filter(k -> k.key.equals(key)).findFirst()
                        .orElseThrow(() -> new IllegalArgumentException(where + " has an unknown key '" + key + "'"));
                if (!(entries instanceof List<?> values) || !values.stream().allMatch(String.class::isInstance)) {
                    throw new IllegalArgumentException(where + " needs a list of texts for '" + key + "'");
                }
                values.forEach(value -> list.entries(plugin, kind).add((String) value));
            });
        });
        return list;
    }

    private Set<String> entries(String plugin, Kind kind) {
        return plugins.computeIfAbsent(plugin, p -> new EnumMap<>(Kind.class)).computeIfAbsent(kind, k -> new TreeSet<>());
    }

    // the actions that aren't in the list. maven itself may do everything
    public List<BuildAction> missing(List<BuildAction> actions) {
        return actions.stream().filter(action -> !owners(action).equals(List.of(MAVEN)) && !contains(action)).toList();
    }

    private boolean contains(BuildAction action) {
        // nobody knows for sure who changed a file that isn't in the recording
        return (action.recorded() ? owners(action).stream().map(plugins::get).filter(Objects::nonNull)
                : plugins.values().stream())
                .flatMap(kinds -> kinds.getOrDefault(action.kind(), Set.of()).stream())
                .anyMatch(entry -> PathPattern.matches(entry, action.what()));
    }

    // when it can have been several plugins, all of them get it. in the next build only the right one may be left
    public void add(List<BuildAction> actions) {
        for (BuildAction action : foldersForMany(actions)) {
            for (String owner : owners(action)) {
                Set<String> entries = entries(owner, action.kind());
                entries.removeIf(entry -> PathPattern.matches(action.what(), entry));
                entries.add(action.what());
            }
        }
    }

    private static List<String> owners(BuildAction action) {
        if (action.goals().isEmpty()) return List.of(action.recorded() ? MAVEN : UNKNOWN);
        return action.goals().stream().map(Goal::plugin).distinct().toList();
    }

    public static List<Finding> findings(List<BuildAction> missing) {
        return foldersForMany(missing).stream().map(action -> {
            String who = action.goals().stream().map(Goal::toString).collect(Collectors.joining(" or "));
            // an editor can have changed the file as well, so this one is no reason to fail the build
            return action.recorded()
                    ? finding(Severity.ERROR, who + " " + action.kind().verb + " " + action.what()
                            + ", which is not in " + FILE_NAME)
                    : finding(Severity.WARNING, action.what() + " was changed during the build"
                            + (who.isEmpty() ? "" : ", probably by " + who + ",") + " and is not in " + FILE_NAME);
        }).toList();
    }

    private static Finding finding(Severity severity, String message) {
        return Finding.of(severity, VALIDATOR, message, RULE_ID, FindingLocation.file(FILE_NAME));
    }

    // a generator that writes a hundred files would hide everything else
    private static List<BuildAction> foldersForMany(List<BuildAction> actions) {
        Map<BuildAction, List<BuildAction>> folders = new LinkedHashMap<>();
        for (BuildAction action : actions) {
            boolean write = action.kind() == Kind.WRITE;
            String folder = write ? action.what().substring(0, action.what().lastIndexOf('/') + 1) + "*" : action.what();
            folders.computeIfAbsent(new BuildAction(action.kind(), folder, action.goals(), action.recorded()),
                    f -> new ArrayList<>()).add(action);
        }
        return folders.entrySet().stream()
                .flatMap(folder -> folder.getValue().size() > MANY
                        ? List.of(folder.getKey()).stream() : folder.getValue().stream())
                .toList();
    }

    public String toJson() {
        if (plugins.isEmpty()) return "{}\n";
        return plugins.entrySet().stream()
                .map(plugin -> "  " + Json.quote(plugin.getKey()) + ": {\n" + plugin.getValue().entrySet().stream()
                        .map(kind -> "    " + Json.quote(kind.getKey().key) + ": [\n" + kind.getValue().stream()
                                .map(entry -> "      " + Json.quote(entry))
                                .collect(Collectors.joining(",\n", "", "\n    ]")))
                        .collect(Collectors.joining(",\n", "", "\n  }")))
                .collect(Collectors.joining(",\n", "{\n", "\n}\n"));
    }
}
