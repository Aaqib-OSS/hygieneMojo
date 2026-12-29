package io.github.hygienelabs.hygiene.validator;

import java.util.List;

/**
 * Something that happened during the build, and the goals that can have done it.
 *
 * @param goals usually one. More when goals ran at the same time and nothing says which one it was,
 *              none when it was Maven itself
 * @param recorded false when only git noticed it, and somebody with an editor can have done it too
 */
public record BuildAction(Kind kind, String what, List<Goal> goals, boolean recorded) {

    public enum Kind {
        SERVER("servers", "talks to"),
        PROGRAM("programs", "starts"),
        READ("reads", "reads"),
        WRITE("writes", "writes");

        final String key;
        final String verb;

        Kind(String key, String verb) {
            this.key = key;
            this.verb = verb;
        }
    }

    // plugin is groupId:artifactId. there is no version in it on purpose, an update shouldn't do more than before
    public record Goal(String plugin, String name) {

        @Override
        public String toString() {
            return plugin.substring(plugin.indexOf(':') + 1) + ":" + name;
        }
    }
}
