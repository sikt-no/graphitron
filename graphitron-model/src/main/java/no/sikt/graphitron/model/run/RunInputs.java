package no.sikt.graphitron.model.run;

import no.sikt.graphitron.model.classpath.EntryStamp;
import no.sikt.graphitron.model.config.ClasspathEntry;
import no.sikt.graphitron.model.config.RunContext;
import no.sikt.graphitron.model.read.SourceStamp;
import no.sikt.graphitron.model.read.ValueText;
import no.sikt.graphitron.model.schema.SchemaLoader;
import no.sikt.graphitron.model.schema.input.SchemaInput;
import no.sikt.graphitron.model.schema.input.SchemaSource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * What a generating run reads, each input under a name with its stamp: the schema files, the
 * configuration, the compile classpath, graphitron itself, the JDK and the locale. Two runs whose inputs are the
 * same generate the same code, which is what lets the second one be skipped.
 *
 * <p>Missing an input here is stale generated code, so {@link #of} takes {@link RunContext} apart by
 * its whole record pattern: a component added to it does not compile until somebody has stamped it
 * or named it as left out. What the generator reads beside the context is held to a list of its own
 * by {@code SystemReadGuardTest}.
 *
 * @param stamps each input's stamp by its name, the most telling first; empty for an input that
 *               could not be stamped, which is never the same as anything
 */
public record RunInputs(Map<String, String> stamps) {

    /** The stamp of a classpath entry that is not there, as {@code target/classes} after a clean. */
    private static final String ABSENT = "absent";

    /** The stamp of an input that cannot be stamped. */
    private static final String UNKNOWN = "";

    public RunInputs {
        stamps = Collections.unmodifiableMap(new LinkedHashMap<>(stamps));
    }

    /**
     * The inputs of a run over {@code ctx}, stamped as they are now.
     *
     * @param graphitron the jars graphitron itself runs from; where nobody could name them, which is
     *                   none, that input is never the same as anything
     */
    public static RunInputs of(RunContext ctx, List<ClasspathEntry> graphitron) {
        return switch (ctx) {
            // Left out: the loader, which reads the classpath again; the store's home, which a
            // generating run has none of; and the source roots, which only dev reads.
            case RunContext(var schemaInputs, var basedir, var graphName, var outputDirectory,
                            var outputResourcesDirectory, var outputPackage, var jooqPackage,
                            var classpathRoots, _, _, var lintConfig, var sessionStateConfig,
                            var tenantColumn, var dependencyVersions, _, var schemaRecipe,
                            var supergraph, var maxAllowedPageSize, var outboxConfig) -> {
                var stamps = new LinkedHashMap<String, String>();
                for (SchemaInput input : schemaInputs) {
                    stamps.put("the schema file " + input.sourceName(), stampOf(input.source()));
                }
                // The order decides which file's members come first in a type several files extend.
                value(stamps, "the order the schema files were last written in", SchemaLoader.oldestFirst(
                    schemaInputs.stream().map(SchemaInput::source)
                        .filter(SchemaSource.File.class::isInstance).map(SchemaSource.File.class::cast).toList()));
                value(stamps, "<schemaInputs>, or the files they match", List.of(schemaInputs, schemaRecipe));
                value(stamps, "the project's directory", basedir);
                value(stamps, "<graphName>", graphName);
                value(stamps, "<outputDirectory>", outputDirectory);
                value(stamps, "the directory of the generated resources", outputResourcesDirectory);
                value(stamps, "<outputPackage>", outputPackage);
                value(stamps, "<jooqPackage>", jooqPackage);
                value(stamps, "<lint>", lintConfig);
                value(stamps, "<sessionState>", sessionStateConfig);
                value(stamps, "<tenantColumn>", tenantColumn);
                value(stamps, "<supergraph>", supergraph);
                value(stamps, "<maxAllowedPageSize>", maxAllowedPageSize);
                value(stamps, "<outbox>", outboxConfig);
                for (ClasspathEntry entry : classpathRoots) {
                    stamps.put("the classpath entry " + entry.path(), stampOf(entry));
                }
                value(stamps, "the compile classpath's entries, or their order", classpathRoots);
                value(stamps, "the versions of jOOQ and graphql-java", dependencyVersions);
                for (ClasspathEntry jar : graphitron) {
                    stamps.put("graphitron's own " + jar.path(), stampOf(jar));
                }
                if (graphitron.isEmpty()) {
                    stamps.put("the jars graphitron runs from", UNKNOWN);
                } else {
                    value(stamps, "the jars graphitron runs from", graphitron);
                }
                value(stamps, "the JDK", EntryStamp.ofPlatform());
                value(stamps, "the default locale", Locale.getDefault().toLanguageTag());
                yield new RunInputs(stamps);
            }
        };
    }

    /**
     * The first input that is not what it was in {@code earlier}, by its name, or empty where they
     * are all the same.
     */
    public Optional<String> changedSince(RunInputs earlier) {
        for (var input : stamps.entrySet()) {
            if (input.getValue().equals(UNKNOWN)
                    || !input.getValue().equals(earlier.stamps.get(input.getKey()))) {
                return Optional.of(input.getKey());
            }
        }
        return earlier.stamps.keySet().stream().filter(name -> !stamps.containsKey(name)).findFirst();
    }

    private static void value(Map<String, String> stamps, String name, Object value) {
        stamps.put(name, SourceStamp.of(ValueText.of(value).getBytes(StandardCharsets.UTF_8)));
    }

    private static String stampOf(SchemaSource source) {
        return switch (source) {
            case SchemaSource.File file -> known(SourceStamp.ofFile(file.path()));
            // A label names no file, so nothing says whether what it stands for has moved.
            case SchemaSource.Named _ -> UNKNOWN;
        };
    }

    private static String stampOf(ClasspathEntry entry) {
        return Files.notExists(entry.path()) ? ABSENT : known(EntryStamp.BY_CONTENT.of(entry));
    }

    private static String known(String stamp) {
        return stamp == null ? UNKNOWN : stamp;
    }
}
