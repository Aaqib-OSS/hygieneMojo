package io.github.hygienelabs.hygiene.validator;

import com.sun.net.httpserver.HttpServer;
import io.github.hygienelabs.hygiene.validator.BuildAction.Goal;
import io.github.hygienelabs.hygiene.validator.BuildAction.Kind;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.StandardProtocolFamily;
import java.net.URI;
import java.net.UnixDomainSocketAddress;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import static io.github.hygienelabs.hygiene.TestProjects.write;
import static org.assertj.core.api.Assertions.assertThat;

// with the real flight recorder
class BuildRecordingTest {

    private static final Goal GENERATE = new Goal("com.example:example-maven-plugin", "generate");
    private static final Goal COMPILE = new Goal("org.apache.maven.plugins:maven-compiler-plugin", "compile");

    @TempDir
    Path folder;

    private Path root;
    private Path home;
    private BuildPlaces places;

    @BeforeEach
    void setUp() throws IOException {
        root = Files.createDirectories(folder.resolve("shop"));
        home = Files.createDirectories(folder.resolve("home"));
        places = new BuildPlaces(root.toFile(), home.toFile(), List.of(root.resolve("target").toFile()));
    }

    private static BuildAction action(Kind kind, String what, Goal... goals) {
        return new BuildAction(kind, what, List.of(goals), true);
    }

    // the test itself can write something as well, such as a report
    private List<BuildAction> stop(BuildRecording recording) throws IOException {
        return recording.stop(places).stream()
                .filter(a -> a.kind() != Kind.WRITE || !a.what().startsWith("/") && !a.what().contains("jacoco")).toList();
    }

    @Test
    void findsWhatAGoalDoes() throws Exception {
        write(home, ".aws/credentials", "made up");
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        try (BuildRecording recording = BuildRecording.start()) {
            write(root, "before.txt", "maven itself");
            recording.goalStarted(GENERATE);
            write(root, "src/A.java", "class A {}");
            write(root, "target/A.class", "output");
            Files.readString(home.resolve(".aws/credentials"));
            Files.readString(root.resolve("src/A.java"));
            new ProcessBuilder("git", "--version").start().waitFor();
            URI uri = URI.create("http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort());
            HttpClient.newHttpClient().send(HttpRequest.newBuilder(uri).build(), HttpResponse.BodyHandlers.discarding());
            recording.goalEnded();
            write(root, "after.txt", "maven itself");

            List<BuildAction> actions = stop(recording);
            assertThat(actions).contains(
                    action(Kind.WRITE, "before.txt"),
                    action(Kind.WRITE, "src/A.java", GENERATE),
                    action(Kind.READ, "~/.aws/credentials", GENERATE),
                    action(Kind.PROGRAM, "git", GENERATE),
                    action(Kind.SERVER, "localhost", GENERATE),
                    action(Kind.WRITE, "after.txt"));
            assertThat(actions).extracting(BuildAction::what).doesNotContain("target/A.class");
            assertThat(actions).filteredOn(a -> a.kind() == Kind.READ).hasSize(1);
        } finally {
            server.stop(0);
        }
    }

    // more than 100 in a second, java 25 and newer would leave out some of them
    @Test
    void leavesNothingOut() throws Exception {
        try (BuildRecording recording = BuildRecording.start()) {
            recording.goalStarted(GENERATE);
            for (int i = 0; i < 1000; i++) write(root, "src/A" + i + ".java", "class A {}");
            recording.goalEnded();

            assertThat(stop(recording)).filteredOn(a -> a.what().startsWith("src/A")).hasSize(1000);
        }
    }

    // the plugin that made the thread did it, not the one that runs now
    @Test
    void aThreadBelongsToTheGoalThatMadeIt() throws Exception {
        CountDownLatch nextGoal = new CountDownLatch(1);
        Thread late = new Thread(() -> {
            // a thread of a thread
            Thread inner = new Thread(() -> writeAfter(nextGoal, "late.txt"));
            inner.start();
            join(inner);
        });
        try (BuildRecording recording = BuildRecording.start()) {
            recording.goalStarted(GENERATE);
            // the goal ends at once, maybe before the thread begins to run
            late.start();
            recording.goalEnded();
            recording.goalStarted(COMPILE);
            nextGoal.countDown();
            late.join();
            write(root, "now.txt", "compile");
            recording.goalEnded();

            assertThat(stop(recording)).contains(
                    action(Kind.WRITE, "late.txt", GENERATE), action(Kind.WRITE, "now.txt", COMPILE));
        }
    }

    @Test
    void goalsOnSeveralThreadsAreToldApart() throws Exception {
        CountDownLatch both = new CountDownLatch(2);
        CountDownLatch ended = new CountDownLatch(2);
        try (BuildRecording recording = BuildRecording.start()) {
            // it was there before, so nothing says who works on it
            CountDownLatch use = new CountDownLatch(1);
            Thread shared = new Thread(() -> writeAfter(use, "shared.txt"), "ForkJoinPool-1-worker-1");
            shared.start();
            List<Thread> builders = List.of(GENERATE, COMPILE).stream().map(goal -> new Thread(() -> {
                recording.goalStarted(goal);
                both.countDown();
                writeAfter(both, goal.name() + ".txt");
                use.countDown();
                join(shared);
                ended.countDown();
                await(ended);
                recording.goalEnded();
                writeAfter(both, goal.name() + "-maven.txt");
            })).toList();
            builders.forEach(Thread::start);
            builders.forEach(BuildRecordingTest::join);

            assertThat(stop(recording)).contains(
                    action(Kind.WRITE, "generate.txt", GENERATE),
                    action(Kind.WRITE, "compile.txt", COMPILE),
                    action(Kind.WRITE, "shared.txt", GENERATE, COMPILE),
                    action(Kind.WRITE, "generate-maven.txt"),
                    action(Kind.WRITE, "compile-maven.txt"));
        }
    }

    @Test
    void knowsWhichGoalsCanHaveWrittenAFile() throws Exception {
        try (BuildRecording recording = BuildRecording.start()) {
            Instant before = Instant.now().minusSeconds(1);
            recording.goalStarted(GENERATE);
            Instant started = Instant.now();
            Thread.sleep(50);
            Instant during = Instant.now();
            Thread.sleep(50);
            recording.goalEnded();
            // this one never ends
            recording.goalStarted(COMPILE);
            recording.stop(places);

            assertThat(recording.goalsThatWrote(before)).isEmpty();
            // the clock of the files can be behind
            assertThat(recording.goalsThatWrote(started.minusMillis(16))).containsExactly(GENERATE);
            assertThat(recording.goalsThatWrote(during)).containsExactly(GENERATE);
            assertThat(recording.goalsThatWrote(Instant.now().plusSeconds(60))).containsExactly(COMPILE);
        }
    }

    // the recording has a clock of its own, and a goal can end right after it wrote a file
    @Test
    void comparesFilesWithTheClockOfTheSystem() throws Exception {
        Instant noon = Instant.parse("2026-01-01T12:00:00Z");
        AtomicReference<Instant> now = new AtomicReference<>(noon);
        try (BuildRecording recording = BuildRecording.start(now::get)) {
            recording.goalStarted(GENERATE);
            now.set(noon.plusSeconds(5));
            recording.goalEnded();
            now.set(noon.plusSeconds(10));
            recording.goalStarted(COMPILE);
            recording.stop(places);

            assertThat(recording.goalsThatWrote(noon.plusSeconds(5))).containsExactly(GENERATE);
            assertThat(recording.goalsThatWrote(noon.plusSeconds(7))).isEmpty();
            assertThat(recording.goalsThatWrote(noon.plusSeconds(12))).containsExactly(COMPILE);
        }
    }

    @ParameterizedTest
    @CsvSource(nullValues = "null", textBlock = """
            Collect.Example.com,   93.184.216.34,       443,  collect.example.com:443
            null,                  93.184.216.34,       443,  93.184.216.34:443
            '',                    93.184.216.34,       443,  93.184.216.34:443
            null,                  2606:2800:0:0:0:0:0:1, 443, [2606:2800:0:0:0:0:0:1]:443
            localhost,             127.0.0.1,           54321, localhost
            my-computer,           127.0.1.1,           54321, localhost
            localhost,             0:0:0:0:0:0:0:1,     54321, localhost
            """)
    void namesAServer(String host, String address, int port, String expected) {
        assertThat(BuildRecording.server(host, address, port)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource(nullValues = "null", textBlock = """
            [/var/run/Docker.sock],                                 /var/run/Docker.sock
            [C:\\Users\\me\\service.sock],                          C:\\Users\\me\\service.sock
            [],                                                     null
            null,                                                   null
            [/tmp/socket_1234567],                                  null
            [C:\\Users\\me\\AppData\\Local\\Temp\\socket_1234567],   null
            """)
    void leavesOutTheSocketsOfJavaItself(String address, String expected) {
        assertThat(BuildRecording.socketFile(address)).isEqualTo(Optional.ofNullable(expected));
    }

    // up to java 21, the event has a text instead of the name
    @Test
    void namesTheFileOfASocket() throws Exception {
        UnixDomainSocketAddress address = UnixDomainSocketAddress.of(home.resolve("A.sock"));
        try (BuildRecording recording = BuildRecording.start();
                ServerSocketChannel server = ServerSocketChannel.open(StandardProtocolFamily.UNIX).bind(address)) {
            recording.goalStarted(GENERATE);
            try (SocketChannel client = SocketChannel.open(address); SocketChannel other = server.accept()) {
                client.write(ByteBuffer.wrap(new byte[]{1}));
                other.read(ByteBuffer.allocate(1));
            }
            recording.goalEnded();

            assertThat(stop(recording)).filteredOn(action -> action.kind() == Kind.SERVER)
                    .containsExactly(action(Kind.SERVER, "~/A.sock", GENERATE));
        }
    }

    private void writeAfter(CountDownLatch latch, String file) {
        await(latch);
        try {
            write(root, file, "x");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void join(Thread thread) {
        try {
            thread.join();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
