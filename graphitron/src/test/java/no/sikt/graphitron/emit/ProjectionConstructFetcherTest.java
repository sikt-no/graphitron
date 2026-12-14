package no.sikt.graphitron.emit;

import com.palantir.javapoet.TypeSpec;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ColumnValuesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.NodeIdEncoderClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.SelectionOccurrencesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.TableAliasesClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.tier.UnitTier;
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
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a {@code @construct} under a table parent is emitted as, compiled beside the unit whose slot
 * columns and absence flags it reads and called on a row: the unit selecting each slot under the alias
 * {@link ProjectionEmitter#slotAlias} declares, the record {@link ProjectionEmitter#constructRecord}
 * renders in the order the store states, the construct fetcher building it or answering null where
 * the row states the occurrence absent, and the type's field fetchers reading it back, the foreign
 * node id through the owner's encoder. Read from the {@code scenarios/construct-slot} fact document's
 * Film, whose originalLanguage and originalOwner are filled from original_language_id and title.
 */
@UnitTier
class ProjectionConstructFetcherTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "constructfetcher";

    private static EmittedCodeHarness harness;
    private static Class<?> film;
    private static Method originalLanguage;
    private static Method originalOwner;
    private static Method languageId;
    private static Method label;
    private static Method owner;
    private static Method encode;

    private record Read(Map<String, ProjectionQuery.Unit> units, ConstructEmission constructs,
                        List<NodeIdEncoderQuery.Node> nodes, List<NodeIdEncoderQuery.ForeignShape> foreign) {}

    @BeforeAll
    static void emit() throws Exception {
        var read = FACTS.read("scenarios/construct-slot", graph -> new Read(ProjectionQuery.read(graph.handle()),
            ConstructEmission.read(graph.handle()), NodeIdEncoderQuery.read(graph.handle()),
            NodeIdEncoderQuery.readForeignShapes(graph.handle())));
        var result = ProjectionEmitter.emitAll(read.units(), PACKAGE).get("Film");
        if (!(result instanceof ProjectionEmitter.Result.Emitted emitted)) {
            throw new IllegalStateException("Film is not emitted: " + result);
        }
        var language = read.constructs().types().get("LanguageStub");
        var ownerStub = read.constructs().types().get("OwnerStub");
        var compiled = new HashMap<String, TypeSpec>();
        compiled.put(PACKAGE + ".types.Film", emitted.unit());
        compiled.put(PACKAGE + ".constructs.LanguageStub", ProjectionEmitter.constructRecord(language));
        compiled.put(PACKAGE + ".constructs.OwnerStub", ProjectionEmitter.constructRecord(ownerStub));
        var filmFetchers = TypeSpec.classBuilder("FilmFetchers").addModifiers(Modifier.PUBLIC);
        for (var arm : read.units().get("Film").arms()) {
            if (!arm.construct()) continue;
            var nesting = new ProjectionFlip.Nesting(arm.coordinate(), "Film", arm.chain(), arm.absence() != null);
            filmFetchers.addMethod(ProjectionEmitter.constructFetcher(PACKAGE, nesting,
                read.constructs().constructOf(arm.coordinate()).orElseThrow(), arm.slots()));
        }
        compiled.put(PACKAGE + ".fetchers.FilmFetchers", filmFetchers.build());
        for (var type : List.of(language, ownerStub)) {
            var fetchers = TypeSpec.classBuilder(type.name() + "Fetchers").addModifiers(Modifier.PUBLIC);
            type.fields().forEach(f -> fetchers.addMethod(ProjectionEmitter.componentFetcher(PACKAGE, type, f)));
            compiled.put(PACKAGE + ".fetchers." + type.name() + "Fetchers", fetchers.build());
        }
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
        var fetchers = harness.load(PACKAGE + ".fetchers.FilmFetchers");
        originalLanguage = fetchers.getMethod("originalLanguage", Object.class);
        originalOwner = fetchers.getMethod("originalOwner", Object.class);
        var languageFetchers = harness.load(PACKAGE + ".fetchers.LanguageStubFetchers");
        languageId = languageFetchers.getMethod("languageId", DataFetchingEnvironment.class);
        label = languageFetchers.getMethod("label", DataFetchingEnvironment.class);
        owner = harness.load(PACKAGE + ".fetchers.OwnerStubFetchers").getMethod("owner", DataFetchingEnvironment.class);
        encode = Arrays.stream(harness.load(PACKAGE + ".util." + NodeIdEncoderClassGenerator.CLASS_NAME).getMethods())
            .filter(m -> m.getName().equals(NodeIdHelperNames.encodeForeign("70001"))).findFirst().orElseThrow();
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    @Test
    @DisplayName("the unit declares each slot under the alias the emitter composes, so the fetcher reads what it selects")
    void slotAliasesAgree() throws Exception {
        assertThat(film.getField("SLOT$originalLanguage$language_id").get(null))
            .isEqualTo(ProjectionEmitter.slotAlias("Film", List.of("originalLanguage"), "language_id"));
        assertThat(film.getField("SLOT$originalLanguage$label").get(null))
            .isEqualTo(ProjectionEmitter.slotAlias("Film", List.of("originalLanguage"), "label"));
        assertThat(film.getField("SLOT$originalOwner$language_id").get(null))
            .isEqualTo(ProjectionEmitter.slotAlias("Film", List.of("originalOwner"), "language_id"));
    }

    @Test
    @DisplayName("the record holds one component per slot, in the order the store states")
    void recordComponents() throws Exception {
        var components = Arrays.stream(harness.load(PACKAGE + ".constructs.LanguageStub").getRecordComponents())
            .map(RecordComponent::getName).toList();
        assertThat(components).containsExactly("language_id", "label");
    }

    @Test
    @DisplayName("present: the construct builds its record off the row, and the fields read it back")
    void present() throws Exception {
        var stub = originalLanguage.invoke(null, row(3, "Title"));
        assertThat(languageId.invoke(null, env(stub))).isEqualTo(3);
        assertThat(label.invoke(null, env(stub))).isEqualTo("Title");
    }

    @Test
    @DisplayName("absent: the construct answers null where the row states it, and so do its fields")
    void absent() throws Exception {
        var stub = originalOwner.invoke(null, row(null, "Title"));
        assertThat(stub).isNull();
        assertThat(owner.invoke(null, env(stub))).isNull();
    }

    @Test
    @DisplayName("a foreign node id field encodes its key components with the owner's encoder")
    void foreignNodeId() throws Exception {
        var stub = originalOwner.invoke(null, row(3, "Title"));
        assertThat(owner.invoke(null, env(stub))).isEqualTo(encode.invoke(null, 3));
    }

    /**
     * A row of Film's unit as the construct fetchers read it: the slots under their aliases, and each
     * construct's absence flag, set as the unit computes it from the columns filling the slots.
     */
    private static Record row(Integer originalLanguageId, String title) throws Exception {
        var values = new java.util.LinkedHashMap<Field<?>, Object>();
        values.put(field("SLOT$originalLanguage$language_id", Integer.class), originalLanguageId);
        values.put(field("SLOT$originalLanguage$label", String.class), title);
        values.put(field("SLOT$originalOwner$language_id", Integer.class), originalLanguageId);
        values.put(field("ABSENT$originalLanguage", Boolean.class), originalLanguageId == null && title == null);
        values.put(field("ABSENT$originalOwner", Boolean.class), originalLanguageId == null);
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
