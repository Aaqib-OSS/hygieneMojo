package io.github.hygienelabs.hygiene.validator;

import io.github.hygienelabs.hygiene.validator.BuildAction.Goal;
import io.github.hygienelabs.hygiene.validator.BuildAction.Kind;
import jdk.jfr.Event;
import jdk.jfr.Name;
import jdk.jfr.Recording;
import jdk.jfr.StackTrace;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedThread;
import jdk.jfr.consumer.RecordingFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Records what happens in the JVM of Maven, with the Flight Recorder that is part of Java, and finds out which goal
 * did it. Programs that a goal starts are JVMs and processes of their own, what they do isn't recorded.
 */
public final class BuildRecording implements AutoCloseable {

    // in the recording itself, so that goals and everything else have the same clock
    @Name("hygiene.Goal")
    @StackTrace(false)
    static final class GoalEvent extends Event {
        // no name of the goal, java 17 can lose a text that several threads write at the same time
        long number;
    }

    private static final List<String> FILES_AND_SERVERS =
            List.of("jdk.FileRead", "jdk.FileWrite", "jdk.SocketRead", "jdk.SocketWrite");
    private static final String PROGRAMS = "jdk.ProcessStart";
    private static final String THREADS = "jdk.ThreadStart";
    // the jvm throws events away when it can't keep up
    private static final String LOST = "jdk.DataLoss";
    // threads of the jdk that everybody uses. who made them says nothing about who works on them now
    private static final String SHARED_THREADS = "ForkJoinPool";

    // java has sockets of its own. on windows, each HttpClient wakes itself up with one
    private static final Pattern SOCKET_OF_JAVA = Pattern.compile("(?:.*[/\\\\])?socket_\\d+");

    // linux and windows take the time of a file from a clock that is up to 16 milliseconds behind
    private static final Duration FILE_CLOCK = Duration.ofMillis(20);

    // the goal is null when it has ended
    private record Change(long number, long thread, Instant at, Goal goal) {}

    private record Span(Instant from, Instant to) {
        boolean overlaps(Instant first, Instant last) {
            return !last.isBefore(from) && !first.isAfter(to);
        }
    }

    // recorded has the clock of the recording, system the one that files have too. alive are the threads at the end
    // of the goal, sorted
    private record Run(Goal goal, long thread, Span recorded, Span system, long[] alive) {
        boolean covers(Instant time) {
            return recorded.overlaps(time, time);
        }

        // a new thread only gets into the recording when it begins to run, a short goal can be over by then
        boolean made(long thread, Instant start) {
            return covers(start) || start.isAfter(recorded.to()) && Arrays.binarySearch(alive, thread) >= 0;
        }
    }

    private record Moment(Kind kind, String what, long thread, Instant at) {}

    private record Start(long parent, String name, Instant at) {}

    private final Recording recording = new Recording();
    private final InstantSource clock;
    private final AtomicLong number = new AtomicLong();
    private final long mavenThread = Thread.currentThread().getId();
    // the number of the event at the start of a goal
    private final Map<Long, Goal> goalOfNumber = new ConcurrentHashMap<>();
    // the number of each event. the clock of the recording slowly drifts away from the one of the system
    private final Map<Long, Instant> systemTimes = new ConcurrentHashMap<>();
    // the number of the event at the end of a goal, and the threads at that time
    private final Map<Long, long[]> alive = new ConcurrentHashMap<>();
    // in the order in which they ended
    private final List<Run> runs = new ArrayList<>();
    private final Map<Long, Start> starts = new HashMap<>();
    private boolean complete = true;

    private BuildRecording(InstantSource clock) {
        this.clock = clock;
    }

    // throws an exception when this jvm has no flight recorder
    public static BuildRecording start() {
        return start(InstantSource.system());
    }

    static BuildRecording start(InstantSource clock) {
        BuildRecording started = new BuildRecording(clock);
        started.recording.setName("HygieneMojo");
        for (String event : FILES_AND_SERVERS) {
            // otherwise short ones are left out, and newer versions of java stop after 100 in a second
            started.recording.enable(event).withoutStackTrace().withThreshold(Duration.ZERO).with("throttle", "off");
        }
        started.recording.enable(PROGRAMS).withoutStackTrace();
        started.recording.enable(THREADS).withoutStackTrace();
        started.recording.enable(LOST);
        started.recording.enable(GoalEvent.class);
        started.recording.start();
        return started;
    }

    // on the thread that the goal runs on
    public void goalStarted(Goal goal) {
        long start = number.getAndIncrement();
        goalOfNumber.put(start, goal);
        change(start);
    }

    public void goalEnded() {
        long end = number.getAndIncrement();
        alive.put(end, threads());
        change(end);
    }

    private static long[] threads() {
        ThreadGroup group = Thread.currentThread().getThreadGroup();
        while (group.getParent() != null) group = group.getParent();
        Thread[] threads = new Thread[group.activeCount() * 2 + 32];
        int count = group.enumerate(threads);
        return Arrays.stream(threads, 0, count).mapToLong(Thread::getId).sorted().toArray();
    }

    private void change(long number) {
        systemTimes.put(number, clock.instant());
        GoalEvent event = new GoalEvent();
        event.number = number;
        event.commit();
    }

    // ends the recording. each action is in it once for the same goal
    public List<BuildAction> stop(BuildPlaces places) throws IOException {
        recording.stop();
        Path file = Files.createTempFile("hygiene-build", ".jfr");
        try {
            recording.dump(file);
            return read(file, places);
        } finally {
            Files.deleteIfExists(file);
            close();
        }
    }

    @Override
    public void close() {
        recording.close();
    }

    private List<BuildAction> read(Path file, BuildPlaces places) throws IOException {
        List<Change> changes = new ArrayList<>();
        List<Moment> moments = new ArrayList<>();
        // the events have no order, so first take what counts and then look for the goals
        try (RecordingFile events = new RecordingFile(file)) {
            while (events.hasMoreEvents()) {
                RecordedEvent event = events.readEvent();
                long thread = id(event.getThread());
                Instant at = event.getStartTime();
                switch (event.getEventType().getName()) {
                    case "hygiene.Goal" -> {
                        long change = event.getLong("number");
                        changes.add(new Change(change, thread, at, goalOfNumber.get(change)));
                    }
                    case THREADS -> {
                        RecordedThread started = event.getThread("thread");
                        starts.put(id(started), new Start(id(event.getThread("parentThread")), started.getJavaName(), at));
                    }
                    case PROGRAMS -> Programs.in(event.getString("command"))
                            .forEach(program -> moments.add(new Moment(Kind.PROGRAM, program, thread, at)));
                    case "jdk.SocketRead", "jdk.SocketWrite" -> server(event, places)
                            .ifPresent(server -> moments.add(new Moment(Kind.SERVER, server, thread, at)));
                    case "jdk.FileRead" -> file(event).flatMap(places::read)
                            .ifPresent(path -> moments.add(new Moment(Kind.READ, path, thread, at)));
                    case "jdk.FileWrite" -> file(event).flatMap(places::written)
                            .ifPresent(path -> moments.add(new Moment(Kind.WRITE, path, thread, at)));
                    case LOST -> complete = false;
                    default -> {
                        // somebody else records as well
                    }
                }
            }
        }
        findRuns(changes);

        Set<Long> goalThreads = new HashSet<>(Set.of(mavenThread));
        runs.forEach(run -> goalThreads.add(run.thread()));
        Set<BuildAction> actions = new LinkedHashSet<>();
        moments.sort(Comparator.comparing(Moment::at));
        for (Moment moment : moments) {
            List<Goal> goals = goalsOf(moment, goalThreads);
            actions.add(new BuildAction(moment.kind(), moment.what(), goals, true));
        }
        return List.copyOf(actions);
    }

    private void findRuns(List<Change> changes) {
        changes.sort(Comparator.comparingLong(Change::number));
        Map<Long, Change> running = new HashMap<>();
        for (Change change : changes) {
            Change started = change.goal() != null
                    ? running.put(change.thread(), change) : running.remove(change.thread());
            if (started != null) {
                runs.add(new Run(started.goal(), started.thread(), new Span(started.at(), change.at()),
                        new Span(systemTimes.get(started.number()), systemTimes.get(change.number())),
                        alive.getOrDefault(change.number(), new long[0])));
            }
        }
        // still running when the recording ended
        running.values().forEach(started -> runs.add(new Run(started.goal(), started.thread(),
                new Span(started.at(), Instant.MAX), new Span(systemTimes.get(started.number()), Instant.MAX), new long[0])));
    }

    // empty for maven itself
    private List<Goal> goalsOf(Moment moment, Set<Long> goalThreads) {
        long thread = moment.thread();
        for (Run run : runs) {
            if (run.thread() == thread && run.covers(moment.at())) return List.of(run.goal());
        }
        // the goal that made a thread is behind everything the thread does, also when the goal has already ended
        while (!goalThreads.contains(thread)) {
            Start start = starts.get(thread);
            if (start == null || start.name() == null || start.name().startsWith(SHARED_THREADS)) {
                return goals(run -> run.covers(moment.at()));
            }
            for (Run run : runs) {
                if (run.thread() == start.parent() && run.made(thread, start.at())) return List.of(run.goal());
            }
            thread = start.parent();
        }
        // between two goals, maven works on these threads
        return List.of();
    }

    // false when a part of the build is missing
    public boolean isComplete() {
        return complete;
    }

    // the goals that can have written a file with this time
    public List<Goal> goalsThatWrote(Instant fileTime) {
        return goals(run -> run.system().overlaps(fileTime, fileTime.plus(FILE_CLOCK)));
    }

    private List<Goal> goals(Predicate<Run> ran) {
        return runs.stream().filter(ran).map(Run::goal)
                .distinct().sorted(Comparator.comparing(Goal::toString)).toList();
    }

    // null for the standard streams
    private static Optional<String> file(RecordedEvent event) {
        return Optional.ofNullable(event.getString("path"));
    }

    private static long id(RecordedThread thread) {
        return thread == null ? -1 : thread.getJavaThreadId();
    }

    private static Optional<String> server(RecordedEvent event, BuildPlaces places) {
        String address = event.getString("address");
        int port = event.getInt("port");
        return port > 0 ? Optional.of(server(event.getString("host"), address, port))
                : socketFile(address).flatMap(places::socket);
    }

    // a socket can be a file, such as the one of docker. the side that waits for others doesn't know a name
    static Optional<String> socketFile(String address) {
        String path = address == null ? "" : address.replaceAll("^\\[|]$", "");
        return path.isEmpty() || SOCKET_OF_JAVA.matcher(path).matches() ? Optional.empty() : Optional.of(path);
    }

    // what stays on this computer has a new port in every build
    static String server(String host, String address, int port) {
        if (address != null && address.matches("127\\..*|0:0:0:0:0:0:0:1(?:%.*)?|::1")) return "localhost";
        String name = host == null || host.isBlank() ? address : host.toLowerCase(Locale.ROOT);
        return (name != null && name.contains(":") ? "[" + name + "]" : name) + ":" + port;
    }
}
