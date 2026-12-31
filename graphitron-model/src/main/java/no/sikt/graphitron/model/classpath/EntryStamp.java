package no.sikt.graphitron.model.classpath;

import no.sikt.graphitron.model.config.ClasspathEntry;
import no.sikt.graphitron.model.read.SourceStamp;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;

/**
 * What a classpath entry is, as something a later reading can compare: the one rule behind every
 * stamp of an entry. Null where the entry cannot be stamped, which reads as changed.
 *
 * <p>What a Maven repository holds is stamped by its identity: the one the producer read off Maven's
 * checksum sidecar where it could vouch for one, which is a release resolved from a repository, and
 * its bytes hashed otherwise, which is a locally installed jar that can be replaced under its
 * coordinate. How what the workspace builds is stamped is the caller's to choose, a miss costing
 * one caller more than another.
 */
public enum EntryStamp {

    /**
     * What the workspace builds by length and modification time. Build output is rewritten by every
     * compile, and this misses only a rewrite of identical length at the same millisecond. For the
     * store, where a miss is a stale fact and a {@code dev} session asks on every round.
     */
    BY_TIME {
        @Override
        String built(Path file) throws IOException {
            return SourceStamp.of((Files.size(file) + "\u0001"
                + Files.getLastModifiedTime(file).toMillis()).getBytes(StandardCharsets.UTF_8));
        }

        /**
         * Every file under the directory by path, length and modification time, read in one
         * attribute call per file and digested in the order the walk meets them. Visit order rather
         * than sorted, because sorting needs every line held first and the stamp only has to move
         * when the tree does. An order that shifted under an unchanged tree would read the entry
         * once more, which is the safe direction; measured over sakila's twelve directories, six
         * thousand files, this walk is a fifth of the sorted one.
         */
        @Override
        String directory(Path directory) throws IOException {
            var digest = SourceStamp.streamed();
            Files.walkFileTree(directory, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                    if (attributes.isRegularFile()) {
                        digest.update((directory.relativize(file) + "\u0001" + attributes.size()
                            + "\u0001" + attributes.lastModifiedTime().toMillis() + "\n")
                            .getBytes(StandardCharsets.UTF_8));
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
            return digest.stamp();
        }
    },

    /**
     * What the workspace builds by its bytes. For a run that does nothing where its inputs are the
     * same, where a miss would be stale generated code.
     */
    BY_CONTENT {
        @Override
        String built(Path file) {
            return SourceStamp.ofFile(file);
        }

        @Override
        String directory(Path directory) throws IOException {
            var digest = SourceStamp.streamed();
            try (var files = Files.walk(directory)) {
                for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
                    byte[] content = Files.readAllBytes(file);
                    digest.update((directory.relativize(file) + "\u0001" + content.length + "\u0001")
                        .getBytes(StandardCharsets.UTF_8));
                    digest.update(content);
                }
            }
            return digest.stamp();
        }
    };

    abstract String built(Path file) throws IOException;

    abstract String directory(Path directory) throws IOException;

    /** The stamp of {@code entry}, or null where it cannot be read. */
    public final String of(ClasspathEntry entry) {
        Path path = entry.path();
        try {
            if (Files.isDirectory(path)) {
                return directory(path);
            }
            // A module's own jar under its own tree. Not every entry naming a module: an installed
            // copy of one sits in the repository and is that repository's to vouch for.
            if (builtByWorkspace(entry)) {
                return built(path);
            }
        } catch (IOException | RuntimeException e) {
            return null;
        }
        return entry.suppliedStamp() != null ? entry.suppliedStamp() : SourceStamp.ofFile(path);
    }

    /** The stamp of the runtime image: its version and vendor, which is what its classes vary with. */
    public static String ofPlatform() {
        return Runtime.version() + " " + System.getProperty("java.vendor");
    }

    /** Whether the entry is a workspace module's own output, under that module's own tree. */
    public static boolean builtByWorkspace(ClasspathEntry entry) {
        return entry.module() != null && entry.path().toAbsolutePath().normalize()
            .startsWith(entry.module().baseDirectory().toAbsolutePath().normalize());
    }
}
