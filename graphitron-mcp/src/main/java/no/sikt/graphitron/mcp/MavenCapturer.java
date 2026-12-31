package no.sikt.graphitron.mcp;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Captures a project by running its own Maven with this build's plugin, named by coordinates: the
 * one reading of a project's configuration is the plugin's. The process runs in the project's
 * directory, so its {@code .mvn} settings and the developer's own apply as in any build of theirs.
 *
 * <p>Maven runs on the Java this server runs on, which the plugin was built for, where the one a
 * shell starts it with may be older.
 */
final class MavenCapturer implements CaptureTool.Capturer {

    /** The environment variable naming the Maven to run, where it is not the {@code mvn} on the path. */
    static final String MAVEN_VARIABLE = "GRAPHITRON_MVN";

    /** Past this a capture has hung. The longest measured took half a minute. */
    static final Duration LIMIT = Duration.ofMinutes(10);

    private static final int MOST_LINES = 20;
    private static final int LONGEST_LINE = 1_000;

    private final String maven;
    private final String version;
    private final Duration limit;
    private volatile Process running;

    MavenCapturer(String maven, String version, Duration limit) {
        this.maven = maven;
        this.version = version;
        this.limit = limit;
    }

    static MavenCapturer ofEnvironment() {
        String named = System.getenv(MAVEN_VARIABLE);
        return new MavenCapturer(named == null || named.isBlank() ? "mvn" : named,
            GraphitronMcpServer.version(), LIMIT);
    }

    @Override
    public CaptureTool.Outcome capture(Path pom, Optional<String> execution, Path storeHome) {
        if (GraphitronMcpServer.UNPACKAGED.equals(version)) {
            return new CaptureTool.Outcome.Failed(List.of("This server runs from unpackaged classes, so it does not "
                + "know which graphitron-maven-plugin is its own. Run it from its jar."));
        }
        Path output = null;
        try {
            // A file rather than a pipe: nothing has to drain it while the process runs, and a
            // process that outlives its parent cannot hold it open against us.
            output = Files.createTempFile("graphitron-capture-", ".log");
            var process = new ProcessBuilder(command(pom, execution, storeHome));
            process.directory(pom.getParent().toFile());
            process.environment().put("JAVA_HOME", System.getProperty("java.home"));
            process.redirectErrorStream(true).redirectOutput(output.toFile());
            Process maven = process.start();
            running = maven;
            maven.getOutputStream().close();
            if (!maven.waitFor(limit.toMillis(), TimeUnit.MILLISECONDS)) {
                stop();
                return new CaptureTool.Outcome.Stopped(limit);
            }
            return maven.exitValue() == 0 ? new CaptureTool.Outcome.Finished()
                : new CaptureTool.Outcome.Failed(errors(Files.readString(output, Charset.defaultCharset()).lines().toList()));
        } catch (IOException e) {
            return new CaptureTool.Outcome.Failed(List.of("Maven could not be run as '" + maven + "': " + e.getMessage()
                + ". Put mvn on the server's path, or name it with " + MAVEN_VARIABLE + "."));
        } catch (InterruptedException e) {
            stop();
            Thread.currentThread().interrupt();
            return new CaptureTool.Outcome.Failed(List.of("The server was interrupted."));
        } finally {
            running = null;
            delete(output);
        }
    }

    List<String> command(Path pom, Optional<String> execution, Path storeHome) {
        return List.of(maven, "--batch-mode", "--no-transfer-progress", "--non-recursive", "--file", pom.toString(),
            "no.sikt:graphitron-maven-plugin:" + version + ":capture" + execution.map(id -> "@" + id).orElse(""),
            "-Dstyle.color=never", "-Dgraphitron.capture.store=" + storeHome.toAbsolutePath());
    }

    /** Ends the capture running now, if one is, and waits until its processes are gone. */
    void stop() {
        Process maven = running;
        if (maven == null) {
            return;
        }
        // The launcher script's children first, the JVM that holds the store's file among them.
        var processes = new ArrayList<>(maven.descendants().toList());
        processes.add(maven.toHandle());
        processes.forEach(ProcessHandle::destroyForcibly);
        processes.forEach(process -> process.onExit().completeOnTimeout(process, 10, TimeUnit.SECONDS).join());
    }

    /**
     * What Maven said went wrong, without what it says after every failure; or, where it named no
     * error, the last it said.
     */
    static List<String> errors(List<String> output) {
        var errors = output.stream()
            .filter(line -> line.startsWith("[ERROR]"))
            .map(line -> line.substring("[ERROR]".length()).strip())
            .filter(line -> !line.isEmpty() && !line.startsWith("->") && !line.startsWith("[Help")
                && !line.startsWith("To see the full stack trace") && !line.startsWith("Re-run Maven")
                && !line.startsWith("For more information about the errors"))
            .toList();
        var said = errors.isEmpty() ? output.subList(Math.max(0, output.size() - MOST_LINES), output.size()) : errors;
        return said.stream().limit(MOST_LINES)
            .map(line -> line.length() <= LONGEST_LINE ? line : line.substring(0, LONGEST_LINE) + "…")
            .toList();
    }

    private static void delete(Path output) {
        try {
            if (output != null) {
                Files.deleteIfExists(output);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
