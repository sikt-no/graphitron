package no.sikt.graphitron.rewrite.maven;

import no.sikt.graphitron.model.read.SourceStamp;
import no.sikt.graphitron.model.run.RunInputs;
import no.sikt.graphitron.rewrite.GraphQLRewriteGenerator;
import no.sikt.graphitron.rewrite.GraphQLRewriteGenerator.GenerationResult;
import no.sikt.graphitron.rewrite.GraphQLRewriteGenerator.ShownWarning;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What the last finished {@code generate} read, left and warned of, kept in a file under the build
 * directory. A run whose inputs are the same, and whose files are all as they were left, would write
 * the same files again, so the goal shows the warnings and stops.
 *
 * <p>The file has one line per input, generated file and warning, its fields split by tabs. Its
 * shape needs no version: graphitron's own jars are among the inputs, so a file another graphitron
 * wrote is one whose inputs have changed, and one that cannot be read is no record at all.
 *
 * @param inputs   the stamps of what the run read, taken before it ran
 * @param files    the files the run left, each with the stamp of its content
 * @param warnings what the run warned of
 */
record LastRun(RunInputs inputs, Map<Path, String> files, List<ShownWarning> warnings) {

    private static final String INPUT = "input";
    private static final String FILE = "file";
    private static final String WARNING = "warning";

    /** The record of a run that read {@code inputs} and came to {@code result}. */
    static LastRun of(RunInputs inputs, GenerationResult result) {
        var files = new LinkedHashMap<Path, String>();
        for (Path file : result.emitted()) {
            files.put(file, SourceStamp.ofFile(file));
        }
        return new LastRun(inputs, files, result.warnings());
    }

    /**
     * Why a run is needed again: the first input that changed, or the first generated file that is
     * not as it was left. Empty where a run would change nothing.
     *
     * @param sources       the source directory the run writes to
     * @param outputPackage the package it writes, whose other {@code .java} files a run deletes
     */
    Optional<String> outdatedBy(RunInputs now, Path sources, String outputPackage) {
        return now.changedSince(inputs).map(name -> name + " changed")
            .or(() -> files.entrySet().stream()
                .filter(file -> !file.getValue().equals(SourceStamp.ofFile(file.getKey())))
                .findFirst()
                .map(file -> "the generated " + file.getKey()
                    + (Files.exists(file.getKey()) ? " was edited" : " is gone")))
            .or(() -> GraphQLRewriteGenerator.orphans(sources, outputPackage, files.keySet()).stream()
                .findFirst()
                .map(file -> file + " is not a generated file"));
    }

    /** The record in {@code file}, or empty where there is none that can be read. */
    static Optional<LastRun> read(Path file) {
        var inputs = new LinkedHashMap<String, String>();
        var files = new LinkedHashMap<Path, String>();
        var warnings = new ArrayList<ShownWarning>();
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String[] f = line.split("\t", -1);
                switch (f[0]) {
                    case INPUT -> inputs.put(unescaped(f[1]), f[2]);
                    case FILE -> files.put(Path.of(unescaped(f[1])), f[2]);
                    case WARNING -> warnings.add(new ShownWarning(f[1].isEmpty() ? null : unescaped(f[1]),
                        Integer.parseInt(f[2]), Integer.parseInt(f[3]), unescaped(f[4])));
                    default -> {
                        return Optional.empty();
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
        return Optional.of(new LastRun(new RunInputs(inputs), files, warnings));
    }

    /** Writes the record to {@code file}, which holds the whole of it or is not there. */
    void write(Path file) {
        var lines = new ArrayList<String>();
        inputs.stamps().forEach((name, stamp) -> lines.add(String.join("\t", INPUT, escaped(name), stamp)));
        files.forEach((path, stamp) -> lines.add(String.join("\t", FILE, escaped(path.toString()), stamp)));
        warnings.forEach(w -> lines.add(String.join("\t", WARNING, w.source() == null ? "" : escaped(w.source()),
            String.valueOf(w.line()), String.valueOf(w.column()), escaped(w.message()))));
        try {
            Files.createDirectories(file.getParent());
            Path whole = Files.createTempFile(file.getParent(), file.getFileName().toString(), ".tmp");
            Files.write(whole, lines, StandardCharsets.UTF_8);
            Files.move(whole, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException("could not record the run in " + file, e);
        }
    }

    /** Removes the record, so that a run which fails or is killed leaves none. */
    static void forget(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            throw new UncheckedIOException("could not remove the last run's record " + file, e);
        }
    }

    private static String escaped(String text) {
        return text.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r");
    }

    private static String unescaped(String text) {
        var out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c != '\\') {
                out.append(c);
                continue;
            }
            char escape = text.charAt(++i);
            out.append(switch (escape) {
                case 't' -> '\t';
                case 'n' -> '\n';
                case 'r' -> '\r';
                default -> escape;
            });
        }
        return out.toString();
    }
}
