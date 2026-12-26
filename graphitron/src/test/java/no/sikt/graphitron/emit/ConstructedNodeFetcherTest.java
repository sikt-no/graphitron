package no.sikt.graphitron.emit;

import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ColumnValuesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.NodeIdEncoderClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.SelectionOccurrencesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.TableAliasesClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.tier.PipelineTier;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The id of a node a {@code @construct} builds, as emitted for a table parent: Film's unit, the
 * LanguageNode record, the construct fetcher building it off the row and the node's own id fetcher
 * encoding its key component under the node's type id, compiled together and called on a row the
 * test makes. Read from the {@code scenarios/construct-node} fact document, whose LanguageNode carries
 * {@code @node(typeId: "Language", keyColumns: ["language_id"])} and no {@code @table}.
 */
@PipelineTier
class ConstructedNodeFetcherTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "constructednode";

    private static EmittedCodeHarness harness;
    private static Class<?> film;
    private static Method originalLanguage;
    private static Method id;
    private static Method encode;

    private record Read(Map<String, ProjectionQuery.Unit> units, ConstructEmission constructs,
                        List<NodeIdEncoderQuery.Node> nodes, List<NodeIdEncoderQuery.ForeignShape> foreign) {}

    @BeforeAll
    static void emit() throws Exception {
        var read = FACTS.read("scenarios/construct-node", graph -> new Read(ProjectionQuery.read(graph.handle()),
            ConstructEmission.read(graph.handle()), NodeIdEncoderQuery.read(graph.handle()),
            NodeIdEncoderQuery.readForeignShapes(graph.handle())));
        var result = ProjectionEmitter.emitAll(read.units(), PACKAGE).get("Film");
        if (!(result instanceof ProjectionEmitter.Result.Emitted emitted)) {
            throw new IllegalStateException("Film is not emitted: " + result);
        }
        var node = read.constructs().types().get("LanguageNode");
        var compiled = new HashMap<String, TypeSpec>();
        compiled.put(PACKAGE + ".types.Film", emitted.unit());
        // Every record Film's construct fetchers build, the implicit-id near miss's among them.
        read.constructs().types().forEach((name, type) ->
            compiled.put(PACKAGE + ".constructs." + name, ProjectionEmitter.constructRecord(type)));
        var filmFetchers = TypeSpec.classBuilder("FilmFetchers").addModifiers(Modifier.PUBLIC);
        for (var arm : read.units().get("Film").arms()) {
            if (!arm.construct()) continue;
            var nesting = new ProjectionFlip.Nesting(arm.coordinate(), "Film", arm.chain(), arm.absence() != null);
            filmFetchers.addMethod(ProjectionEmitter.constructFetcher(PACKAGE, nesting,
                read.constructs().constructOf(arm.coordinate()).orElseThrow(), arm.slots()));
        }
        compiled.put(PACKAGE + ".fetchers.FilmFetchers", filmFetchers.build());
        var nodeFetchers = TypeSpec.classBuilder("LanguageNodeFetchers").addModifiers(Modifier.PUBLIC);
        node.fields().forEach(f -> nodeFetchers.addMethod(ProjectionEmitter.componentFetcher(PACKAGE, node, f)));
        compiled.put(PACKAGE + ".fetchers.LanguageNodeFetchers", nodeFetchers.build());
        for (TypeSpec spec : NodeIdEncoderClassGenerator.generate(read.nodes(), read.foreign(), PACKAGE, List.of())) {
            compiled.put(PACKAGE + ".util." + spec.name(), spec);
        }
        for (TypeSpec spec : ColumnValuesClassGenerator.generate()) {
            compiled.put(PACKAGE + ".util." + spec.name(), spec);
        }
        for (TypeSpec spec : SelectionOccurrencesClassGenerator.generate(PACKAGE)) {
            compiled.put(PACKAGE + ".util." + spec.name(), spec);
        }
        for (TypeSpec spec : GraphitronClientExceptionClassGenerator.generate()) {
            compiled.put(PACKAGE + ".schema." + spec.name(), spec);
        }
        for (TypeSpec spec : TableAliasesClassGenerator.generate(PACKAGE)) {
            compiled.put(PACKAGE + ".util." + spec.name(), spec);
        }
        harness = EmittedCodeHarness.compileStrictly(compiled);
        film = harness.load(PACKAGE + ".types.Film");
        originalLanguage = harness.load(PACKAGE + ".fetchers.FilmFetchers").getMethod("originalLanguage", Object.class);
        id = harness.load(PACKAGE + ".fetchers.LanguageNodeFetchers").getMethod("id", DataFetchingEnvironment.class);
        encode = Arrays.stream(harness.load(PACKAGE + ".util." + NodeIdEncoderClassGenerator.CLASS_NAME).getMethods())
            .filter(m -> m.getName().equals(NodeIdHelperNames.encodeForeign("Language"))).findFirst().orElseThrow();
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    @Test
    @DisplayName("the node's own id encodes its key component under the node's type id")
    void ownId() throws Exception {
        var built = originalLanguage.invoke(null, row(3, "Title"));
        assertThat(id.invoke(null, env(built))).isEqualTo(encode.invoke(null, 3));
    }

    @Test
    @DisplayName("absent: the node is absent where its key column is null, its id having nothing to encode")
    void absent() throws Exception {
        var built = originalLanguage.invoke(null, row(null, "Title"));
        assertThat(built).isNull();
        assertThat(id.invoke(null, env(built))).isNull();
    }

    /**
     * A row of Film's unit as the construct fetcher reads it: the slots under their aliases, and the
     * construct's absence flag, set as the unit computes it, the node being absent where its non-null
     * id's key column is null.
     */
    private static Record row(Integer originalLanguageId, String title) throws Exception {
        var values = new java.util.LinkedHashMap<Field<?>, Object>();
        values.put(field("SLOT$originalLanguage$language_id", Integer.class), originalLanguageId);
        values.put(field("SLOT$originalLanguage$name", String.class), title);
        values.put(field("ABSENT$originalLanguage", Boolean.class), originalLanguageId == null);
        var record = DSL.using(SQLDialect.POSTGRES).newRecord(values.keySet().toArray(Field[]::new));
        values.forEach((f, v) -> set(record, f, v));
        return record;
    }

    /** What graphql-java hands a field of the record: the record as the source. */
    private static DataFetchingEnvironment env(Object source) {
        return DataFetchingEnvironmentImpl.newDataFetchingEnvironment().source(source).build();
    }

    private static <T> Field<T> field(String constant, Class<T> type) throws Exception {
        return DSL.field(DSL.name((String) film.getField(constant).get(null)), type);
    }

    @SuppressWarnings("unchecked")
    private static <T> void set(Record record, Field<T> field, Object value) {
        record.set(field, (T) value);
    }
}
