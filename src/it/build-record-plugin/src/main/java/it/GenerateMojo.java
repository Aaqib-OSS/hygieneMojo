package it;

import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;

/** Does what its configuration says, so that the integration builds know what has to be in the record. */
@Mojo(name = "generate", defaultPhase = LifecyclePhase.VALIDATE, threadSafe = true)
public class GenerateMojo extends AbstractMojo {

    // with a + in between, the invoker plugin takes a comma for the end of the goal
    @Parameter(property = "example.does", required = true)
    private String does;

    @Parameter(defaultValue = "${project.basedir}", readonly = true)
    private File basedir;

    @Override
    public void execute() throws MojoExecutionException {
        try {
            for (String what : does.split("[+]")) run(what);
        } catch (IOException | InterruptedException e) {
            throw new MojoExecutionException("could not do " + does, e);
        }
    }

    private void run(String what) throws MojoExecutionException, IOException, InterruptedException {
        Path directory = basedir.toPath();
        switch (what) {
            case "nothing" -> getLog().info("doing nothing");
            // the home directory is made up as well
            case "read" -> Files.readString(Path.of(System.getProperty("user.home"), ".aws", "credentials"));
            case "url" -> URI.create(server()).toURL().openConnection().getInputStream().readAllBytes();
            // this one sends on threads of its own
            case "client" -> HttpClient.newHttpClient().send(
                    HttpRequest.newBuilder(URI.create(server())).build(), HttpResponse.BodyHandlers.ofString());
            case "program" -> new ProcessBuilder("git", "--version", "--user=me:hunter2hunter2").start().waitFor();
            case "write" -> Files.writeString(directory.resolve("Planted.java"), "class Planted {}");
            // not in the recording, only git sees it
            case "copy" -> Files.copy(directory.resolve("pom.xml"), directory.resolve("copied.xml"));
            case "target" -> Files.writeString(Files.createDirectories(directory.resolve("target")).resolve("a.txt"), "a");
            // the goal ends before the thread does something
            case "late" -> new Thread(() -> {
                try {
                    Thread.sleep(700);
                    Files.writeString(directory.resolve("late.txt"), "late");
                } catch (IOException | InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            }).start();
            case "wait" -> Thread.sleep(1500);
            case "fail" -> throw new MojoExecutionException("this goal always fails");
            default -> throw new MojoExecutionException("unknown: " + what);
        }
    }

    private static String server() throws IOException {
        return Files.readString(Path.of(System.getProperty("user.home"), "server.txt")).strip();
    }
}
