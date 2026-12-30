package no.sikt.graphitron.rewrite.maven;

import no.sikt.graphitron.model.read.SourceStamp;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Spike: the inputs a run read and the files it left, and whether both still stand. */
record SpikeSkip(Path file, List<String> inputs, List<Path> outputs) {

    static String tree(Path dir) {
        if (!Files.isDirectory(dir)) {
            return "absent";
        }
        try (var walk = Files.walk(dir)) {
            var digest = SourceStamp.streamed();
            for (var p : walk.filter(Files::isRegularFile).sorted().toList()) {
                digest.update((dir.relativize(p) + "\u0001" + Files.size(p) + "\u0001").getBytes());
                digest.update(Files.readAllBytes(p));
            }
            return digest.stamp();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private List<String> now() {
        var all = new ArrayList<>(inputs);
        outputs.forEach(o -> all.add("output " + o + " " + tree(o)));
        return all.stream().flatMap(String::lines).toList();
    }

    boolean current() {
        try {
            if (!Files.isRegularFile(file)) {
                return false;
            }
            var then = Files.readAllLines(file);
            var now = now();
            now.stream().filter(l -> !then.contains(l)).limit(5)
                .forEach(l -> System.out.println("SPIKE changed: " + l.substring(0, Math.min(200, l.length()))));
            return then.equals(now);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    void record() {
        try {
            Files.createDirectories(file.getParent());
            Files.write(file, now());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
