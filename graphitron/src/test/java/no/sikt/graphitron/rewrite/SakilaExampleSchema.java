package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.model.test.CatalogInput;
import no.sikt.graphitron.model.test.FactGraphs;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Function;

import static no.sikt.graphitron.common.configuration.TestConfiguration.testContext;

/**
 * The sakila example's schema, the whole schema {@code graphitron-sakila-example} generates from,
 * for the tests whose subject is that schema as a consumer writes it: read once, walked once and
 * captured once for the JVM, however many classes ask.
 */
public final class SakilaExampleSchema {

    private static final Path EXAMPLE_GRAPHQL =
        Path.of("..", "graphitron-sakila-example", "src", "main", "resources", "graphql");

    private static volatile String sdl;
    private static volatile GraphitronSchema walked;

    private SakilaExampleSchema() {}

    /** The example's {@code schema.graphqls}. */
    public static String sdl() {
        if (sdl == null) {
            sdl = file("schema.graphqls");
        }
        return sdl;
    }

    /** The example's {@code multitenant.graphqls}, which its multi-tenant build generates from. */
    public static String multitenantSdl() {
        return file("multitenant.graphqls");
    }

    /**
     * The classification walk's model of {@link #sdl()}, built once, leaving to the store the types a
     * {@code @construct} builds as a run does, their constructs read off the example's graph.
     */
    public static synchronized GraphitronSchema walked() {
        if (walked == null) {
            var constructs = read(graph -> no.sikt.graphitron.emit.ConstructEmission.read(graph.handle()));
            walked = TestSchemaHelper.buildSchema(sdl(), testContext(), constructs);
        }
        return walked;
    }

    /**
     * Runs {@code body} over {@link #sdl()}'s graph, captured against the test catalog and the
     * example's classpath; the population captures it on the first read and every later one reads
     * that graph.
     */
    public static <T> T read(Function<FactGraphs.InlineGraph, T> body) {
        return FactGraphs.inline().read("sakila-example", sdl(), CatalogInput.of(testContext()),
            TestSchemaHelper.sakilaExampleClasspath(), body);
    }

    private static String file(String name) {
        try {
            return Files.readString(EXAMPLE_GRAPHQL.resolve(name));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
