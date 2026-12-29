package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.TypeSpec;
import graphql.GraphQLContext;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import graphql.schema.SelectedField;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ColumnValuesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ConnectionHelperClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.OrderByResultClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.PageInfoClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Record1;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.function.Function;
import java.util.stream.Collectors;

import static no.sikt.graphitron.emit.DiscriminatedRootEmitterExecutionTest.counting;
import static no.sikt.graphitron.emit.DiscriminatedRootEmitterExecutionTest.event;
import static no.sikt.graphitron.emit.DiscriminatedRootEmitterExecutionTest.member;
import static no.sikt.graphitron.emit.DiscriminatedRootEmitterExecutionTest.rolledBack;
import static no.sikt.graphitron.emit.DiscriminatedRootEmitterExecutionTest.selected;
import static no.sikt.graphitron.emit.DiscriminatedRootEmitterExecutionTest.selecting;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ChildLoadEmitter}'s keyed page, emitted from {@code scenarios/discriminated-child-connection},
 * compiled and called directly against PostgreSQL with several parents in one batch, the participants'
 * projection units and the selection scaffold stubbed as {@link DiscriminatedRootEmitterExecutionTest}
 * stubs them. What is checked is the batch: every parent's page read by one statement, each in its own
 * order and cut at its own page, sought past one cursor per parent; each participant on a table of its
 * own looked up once across every parent's rows; and every parent's count one grouped statement, read
 * the first time any parent's is, each page and count filtered by the field's condition methods called on
 * the shared table. A plain child connection beside them, {@code Stream.rows}, is the same keyed page
 * selecting one type's projection, with no restriction and no lookup. {@code EventRow.sameStream}
 * starts at the parent's own table and joins back to it on a condition, and {@code EventRow.streams}
 * binds a key the parent holds the foreign key of at the target's own column. Each test writes its
 * rows in a transaction that is rolled back, in an id range of its own.
 */
@ExecutionTier
class ChildLoadEmitterExecutionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "childload";
    private static final String DOCUMENT = "scenarios/discriminated-child-connection";

    private static final RootReadEmitter.Names NAMES = new RootReadEmitter.Names() {
        @Override
        public String launcherMethod(String parentType, String fieldName) {
            return fieldName;
        }


        @Override
        public ClassName conditionsClass(String parentType) {
            return ClassName.get(PACKAGE, "Conditions");
        }

        @Override
        public String conditionMethod(String parentType, String fieldName) {
            return fieldName + "Condition";
        }

        @Override
        public String participantConditionMethod(String parentType, String fieldName, String participantType) {
            return fieldName + "Participant_" + participantType + "Condition";
        }

        @Override
        public String facetBaseConditionMethod(String parentType, String fieldName) {
            return fieldName + "FacetBaseCondition";
        }

        @Override
        public String facetConditionMethod(String parentType, String fieldName, String facet) {
            return fieldName + "Facet_" + facet + "Condition";
        }

        @Override
        public ClassName projectionUnit(String typeName) {
            return ClassName.get(PACKAGE, typeName);
        }

        @Override
        public ClassName selectionOccurrences() {
            return ClassName.get(PACKAGE, "SelectionOccurrences");
        }

        @Override
        public ClassName connectionHelper() {
            return ClassName.get(PACKAGE + ".util", "ConnectionHelper");
        }


        @Override
        public String outputPackage() {
            return PACKAGE;
        }
    };

    private static EmittedCodeHarness harness;
    private static Map<String, Method> bodies;
    private static Class<?> occurrences;

    @BeforeAll
    static void emit() throws Exception {
        var read = FACTS.read(DOCUMENT, graph -> new Read(ChildLoadQuery.read(graph.handle()),
            OrderMethodQuery.read(graph.handle()), ConnectionsQuery.read(graph.handle()),
            ConnectionsQuery.byField(graph.handle()), ConditionQuery.read(graph.handle()),
            NodeIdDecodeQuery.read(graph.handle()), BuildQuery.read(graph.handle()),
            FacetTypesQuery.read(graph.handle())));
        var host = TypeSpec.classBuilder("Bodies").addModifiers(Modifier.PUBLIC);
        for (var field : List.of("Stream.events", "Stream.eventsWhere", "Stream.eventsOfBatch", "Film.contents",
                "Stream.eventsFaceted", "Stream.rows", "EventRow.sameStream", "EventRow.streams", "Stream.rowsList",
                "Stream.eventsList", "Film.contentList")) {
            var parts = field.split("\\.");
            var load = read.loads().loadFor(parts[0], parts[1]).orElse(null);
            assertThat(load).as(field).isNotNull();
            var render = ChildLoadEmitter.render(load, NAMES,
                load.list() ? null : read.byField().at(parts[0], parts[1]));
            host.addMethod(render.body());
            render.helpers().forEach(host::addMethod);
        }
        var units = new ArrayList<JavaFile>();
        units.add(JavaFile.builder(PACKAGE, host.build()).build());
        // The condition method each filtered load calls, rendered from the store as the generator does.
        var conditions = TypeSpec.classBuilder("Conditions").addModifiers(Modifier.PUBLIC);
        var helperNames = new java.util.HashSet<String>();
        for (var row : read.conditions()) {
            if (!row.coordinate().startsWith("Stream.events")) {
                continue;
            }
            var methods = new LinkedHashMap<String, ConditionQuery.Row>();
            methods.put(NAMES.conditionMethod(row.parentType(), row.fieldName()), row);
            if (row.participantType() == null && !row.facets().isEmpty()) {
                // A faceted field's facet base and each facet's own condition, as the condition unit renders them.
                methods.put(NAMES.facetBaseConditionMethod(row.parentType(), row.fieldName()), row.facetBase());
                for (var facet : row.facets()) {
                    methods.put(NAMES.facetConditionMethod(row.parentType(), row.fieldName(), facet),
                        row.facetOwn(facet));
                }
            }
            methods.forEach((name, condition) -> {
                var emitted = (ConditionEmitter.Result.Emitted) ConditionEmitter.emit(condition, name,
                    read.decodes(), CONDITION_RUNTIME,
                    no.sikt.graphitron.render.TableAliasFragments.tableAliasesClass(PACKAGE), read.builds());
                conditions.addMethod(emitted.method());
                emitted.helpers().stream().filter(helper -> helperNames.add(helper.name()))
                    .forEach(conditions::addMethod);
            });
        }
        units.add(JavaFile.builder(PACKAGE, conditions.build()).build());
        for (var spec : no.sikt.graphitron.rewrite.generators.util.TableAliasesClassGenerator.generate(PACKAGE)) {
            units.add(JavaFile.builder(PACKAGE + ".util", spec).build());
        }
        units.add(JavaFile.builder(PACKAGE + ".schema", DiscriminatedRootEmitterExecutionTest.errorRouterStub()).build());
        var runtime = new ConnectionsEmitter.Runtime(
            ClassName.get(PACKAGE + ".util", PageInfoClassGenerator.CLASS_NAME),
            ClassName.get(PACKAGE + ".util", FacetsEmitter.CLASS_NAME),
            ClassName.get(PACKAGE + ".schema", "ErrorRouter"));
        for (var spec : ConnectionsEmitter.emit(read.shapes(), PACKAGE, runtime)) {
            units.add(JavaFile.builder(PACKAGE + ".util", spec).build());
        }
        for (var spec : FacetsEmitter.emit(read.facetsTypes(), PACKAGE)) {
            units.add(JavaFile.builder(PACKAGE + ".util", spec).build());
        }
        units.add(JavaFile.builder(PACKAGE, DiscriminatedRootEmitterExecutionTest.selectionStub()).build());
        for (var type : List.of("Plain", "Note", "Badge", "FilmContent", "ShortContent", "EventRow", "Stream")) {
            units.add(JavaFile.builder(PACKAGE, DiscriminatedRootEmitterExecutionTest.projectionStub(PACKAGE, type)).build());
        }
        units.addAll(OrderMethodEmitter.render(read.orders(), PACKAGE, PACKAGE + ".util"));
        int arity = read.orders().stream().mapToInt(OrderMethodEmitter::arity).max().orElseThrow();
        units.add(JavaFile.builder(PACKAGE + ".util", OrderedEmitter.render(arity, NAMES.connectionHelper())).build());
        units.add(JavaFile.builder(PACKAGE + ".schema", DiscriminatedRootEmitterExecutionTest.contextStub()).build());
        for (var spec : PageInfoClassGenerator.generate()) {
            units.add(JavaFile.builder(PACKAGE + ".util", spec).build());
        }
        for (var spec : ConnectionHelperClassGenerator.generate(PACKAGE, false, OptionalInt.empty())) {
            units.add(JavaFile.builder(PACKAGE + ".util", spec).build());
        }
        for (var spec : ColumnValuesClassGenerator.generate()) {
            units.add(JavaFile.builder(PACKAGE + ".util", spec).build());
        }
        for (var spec : OrderByResultClassGenerator.generate()) {
            units.add(JavaFile.builder(PACKAGE + ".util", spec).build());
        }
        for (var spec : GraphitronClientExceptionClassGenerator.generate()) {
            units.add(JavaFile.builder(PACKAGE + ".schema", spec).build());
        }
        var dir = Files.createTempDirectory("childload");
        var files = new ArrayList<Path>();
        for (var unit : units) {
            files.add(unit.writeToPath(dir));
        }
        harness = EmittedCodeHarness.compileFilesStrictly(files);
        bodies = Arrays.stream(harness.load(PACKAGE + ".Bodies").getDeclaredMethods())
            .collect(Collectors.toMap(Method::getName, Function.identity()));
        occurrences = harness.load(PACKAGE + ".SelectionOccurrences");
    }

    private record Read(ChildLoadQuery.Loads loads, List<OrderMethodQuery.Order> orders,
                        ConnectionsQuery.Shapes shapes, ConnectionsQuery.FieldConnections byField,
                        List<ConditionQuery.Row> conditions, NodeIdDecodeQuery decodes,
                        Map<BuildQuery.Root, BuildQuery.Result> builds,
                        List<FacetTypesQuery.FacetsType> facetsTypes) {}

    /** How a condition reads the request: no fill here reads the context, the session or a node id. */
    private static final FillEmitter.Runtime CONDITION_RUNTIME = new FillEmitter.Runtime(
        key -> com.palantir.javapoet.CodeBlock.of("null"),
        coordinate -> com.palantir.javapoet.CodeBlock.of("null"),
        (member, coordinate) -> com.palantir.javapoet.CodeBlock.of("null"),
        new NodeIdDecodeEmitter.Runtime(ClassName.get(PACKAGE + ".util", "NodeIdEncoder"), PACKAGE));

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    @BeforeEach
    void reset() throws Exception {
        select(selected("title", "Plain"), selected("note", "Note"), selected("badge", "Badge"));
    }

    private static final int A = 930101;
    private static final int B = 930102;
    private static final int C = 930103;

    /**
     * Stream A holds a NOTE with its note row, a BADGE with its badge row and two PLAINs; stream B a
     * NOTE with no note row, a row of a value no participant states and a PLAIN; stream C nothing.
     */
    private static void streams(DSLContext tx) {
        for (int stream : List.of(A, B, C)) {
            tx.insertInto(Tables.JTI_EVENT_STREAM, Tables.JTI_EVENT_STREAM.STREAM_ID, Tables.JTI_EVENT_STREAM.STREAM_NAME)
                .values(stream, "stream " + stream).execute();
        }
        streamEvent(tx, 930111, "NOTE", A);
        streamEvent(tx, 930112, "BADGE", A);
        streamEvent(tx, 930113, "PLAIN", A);
        streamEvent(tx, 930114, "PLAIN", A);
        streamEvent(tx, 930121, "NOTE", B);
        streamEvent(tx, 930122, "OTHER", B);
        streamEvent(tx, 930123, "PLAIN", B);
        tx.insertInto(Tables.JTI_EVENT_NOTE, Tables.JTI_EVENT_NOTE.EVENT_ID, Tables.JTI_EVENT_NOTE.EVENT_KIND,
                Tables.JTI_EVENT_NOTE.NOTE)
            .values(930111, "NOTE", "stream note").execute();
        tx.insertInto(Tables.JTI_EVENT_BADGE, Tables.JTI_EVENT_BADGE.JTI_EVENT_BADGE_ID,
                Tables.JTI_EVENT_BADGE.EVENT_ID, Tables.JTI_EVENT_BADGE.EVENT_KIND, Tables.JTI_EVENT_BADGE.BADGE)
            .values(940112, 930112, "BADGE", "silver").execute();
    }

    private static void streamEvent(DSLContext tx, int id, String kind, int stream) {
        event(tx, id, kind);
        tx.update(Tables.JTI_EVENT).set(Tables.JTI_EVENT.STREAM_ID, stream).where(Tables.JTI_EVENT.EVENT_ID.eq(id))
            .execute();
    }

    @Test
    void everyParentsPageIsOneStatementEachInItsOwnOrderAndCutAtItsOwnPage() {
        var ran = rolledBack(tx -> {
            streams(tx);
            return load(tx, Map.of("first", 2), A, B, C);
        });
        assertThat(ran.statements()).as("one page for every parent, one Note and one Badge lookup across them")
            .isEqualTo(3);
        assertThat(ran.ids(A)).containsExactly(930111, 930112);
        assertThat(ran.hasNext(A)).isTrue();
        assertThat(ran.ids(B)).as("a value no participant states is on no parent's page").containsExactly(930121, 930123);
        assertThat(ran.hasNext(B)).isFalse();
        assertThat(ran.ids(C)).as("a parent with no rows has an empty page").isEmpty();
        assertThat(ran.nodes(A).get(0).get("note")).as("Note's row, merged in").isEqualTo("stream note");
        assertThat(ran.nodes(A).get(1).get("badge")).isEqualTo("silver");
        assertThat(ran.nodes(B).get(0).field("note")).as("a note with no row of its own still has the field")
            .isNotNull();
        assertThat(ran.nodes(B).get(0).get("note")).isNull();
    }

    @Test
    void everyParentsListIsOneStatementEachInItsOwnOrderWithEveryRowItReaches() {
        var ran = rolledBack(tx -> {
            streams(tx);
            return load(tx, "eventsList$Load", Map.of(), List.of(), Tables.JTI_EVENT_STREAM.STREAM_ID, A, B, C);
        });
        assertThat(ran.statements()).as("one list for every parent, one Note and one Badge lookup across them")
            .isEqualTo(3);
        assertThat(ran.listIds(A)).as("every row, not a page").containsExactly(930111, 930112, 930113, 930114);
        assertThat(ran.listIds(B)).as("a value no participant states is in no parent's list")
            .containsExactly(930121, 930123);
        assertThat(ran.list(C)).as("a parent with no rows has an empty list").isEmpty();
        assertThat(ran.list(A).get(0).get("note")).as("Note's row, merged in").isEqualTo("stream note");
        assertThat(ran.list(A).get(1).get("badge")).isEqualTo("silver");
    }

    @Test
    void aPlainChildsListIsOneStatementOfItsTypesProjection() {
        var ran = rolledBack(tx -> {
            streams(tx);
            return load(tx, "rowsList$Load", Map.of(), List.of(), Tables.JTI_EVENT_STREAM.STREAM_ID, A, B, C);
        });
        assertThat(ran.statements()).as("one list for every parent and no lookup").isEqualTo(1);
        assertThat(ran.listIds(A)).containsExactly(930111, 930112, 930113, 930114);
        assertThat(ran.listIds(B)).as("every row of the table, whatever its kind").containsExactly(930121, 930122, 930123);
        assertThat(ran.list(C)).isEmpty();
    }

    @Test
    void aPlainChildsPagesAreOneStatementOfItsTypesProjectionKeptToNoParticipant() {
        var ran = rolledBack(tx -> {
            streams(tx);
            return load(tx, "rows$Load", Map.of("first", 2), A, B, C);
        });
        assertThat(ran.statements()).as("one page for every parent and no lookup").isEqualTo(1);
        assertThat(ran.ids(A)).containsExactly(930111, 930112);
        assertThat(ran.hasNext(A)).isTrue();
        assertThat(ran.ids(B)).as("every row of the table, whatever its kind").containsExactly(930121, 930122);
        assertThat(ran.hasNext(B)).isTrue();
        assertThat(ran.ids(C)).isEmpty();
        assertThat(ran.nodes(A).get(0).field(Tables.JTI_EVENT.TITLE)).as("the projection's columns").isNotNull();
    }

    @Test
    void eachParentIsSoughtPastTheCursorOnItsOwnPage() {
        var ran = rolledBack(tx -> {
            streams(tx);
            var firstPage = load(tx, Map.of("first", 2), A, B);
            var cursor = firstPage.cursors(A).get(1);
            var args = new LinkedHashMap<String, Object>();
            args.put("first", 2);
            args.put("after", cursor);
            return load(tx, args, A, B);
        });
        assertThat(ran.ids(A)).as("A's page past its second row").containsExactly(930113, 930114);
        assertThat(ran.hasNext(A)).isFalse();
        assertThat(ran.ids(B)).as("B's rows past the same cursor, cut at its own page")
            .containsExactly(930121, 930123);
    }

    @Test
    void aBackwardPageCutsEachParentFromItsEnd() {
        var ran = rolledBack(tx -> {
            streams(tx);
            return load(tx, Map.of("last", 1), A, B);
        });
        assertThat(ran.ids(A)).containsExactly(930114);
        assertThat(ran.hasPrevious(A)).isTrue();
        assertThat(ran.ids(B)).containsExactly(930123);
    }

    @Test
    void everyParentsFacetsAreOneGroupedStatementBucketedUnderItsOwnRows() {
        var read = rolledBack(tx -> {
            streams(tx);
            var ran = load(tx, "eventsFaceted$Load", Map.of("first", 1), List.of("edges", "nodes", "kind", "note"),
                Tables.JTI_EVENT_STREAM.STREAM_ID, A, B, C);
            var counted = counting(tx);
            try {
                var context = harness.load(PACKAGE + ".schema.GraphitronContext");
                context.getField("dsl").set(null, counted.dsl());
                var out = new LinkedHashMap<String, Map<String, Integer>>();
                for (int stream : List.of(A, B, C)) {
                    var record = member(ran.connections().get(stream), "facets", ran.env());
                    for (var facet : List.of("kind", "note")) {
                        var values = new LinkedHashMap<String, Integer>();
                        for (var bucket : (List<?>) member(record, FacetsEmitter.memberName(facet))) {
                            values.put(String.valueOf(member(bucket, "value")), (Integer) member(bucket, "count"));
                        }
                        out.put(stream + "." + facet, values);
                    }
                }
                return Map.entry(out, counted.statements().get());
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        });
        var buckets = read.getKey();
        assertThat(buckets.get(A + ".kind")).as("A's rows by kind, whatever its page holds")
            .containsOnly(Map.entry("NOTE", 1), Map.entry("BADGE", 1), Map.entry("PLAIN", 2));
        assertThat(buckets.get(B + ".kind")).as("a value no participant states is in no parent's buckets")
            .containsOnly(Map.entry("NOTE", 1), Map.entry("PLAIN", 1));
        assertThat(buckets.get(C + ".kind")).as("a parent with no rows has no buckets").isEmpty();
        assertThat(buckets.get(A + ".note")).as("A's rows by the note their step reaches")
            .containsOnly(Map.entry("stream note", 1));
        assertThat(buckets.get(B + ".note")).as("a note with no row of its own reaches no bucket").isEmpty();
        assertThat(buckets.get(C + ".note")).isEmpty();
        assertThat(read.getValue()).as("one statement for every parent's facets").isEqualTo(1);
    }

    @Test
    void everyParentsCountIsOneGroupedStatementReadOnce() {
        var counts = rolledBack(tx -> {
            streams(tx);
            var ran = load(tx, Map.of("first", 1), A, B, C);
            var counted = counting(tx);
            try {
                var context = harness.load(PACKAGE + ".schema.GraphitronContext");
                context.getField("dsl").set(null, counted.dsl());
                var out = new ArrayList<Integer>();
                for (int stream : List.of(A, B, C)) {
                    out.add(((Number) member(ran.connections().get(stream), "totalCount", ran.env())).intValue());
                }
                out.add(counted.statements().get());
                return out;
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        });
        assertThat(counts.subList(0, 3)).as("each parent's rows under the participants' values").containsExactly(4, 2, 0);
        assertThat(counts.get(3)).as("one statement for every parent's count").isEqualTo(1);
    }

    @Test
    void everyParentsPageAndCountAreFilteredByTheFieldsConditionsInOneStatement() {
        var answers = rolledBack(tx -> {
            streams(tx);
            untitled(tx, 930112);
            untitled(tx, 930123);
            var out = new LinkedHashMap<String, Object>();
            var prefixed = load(tx, "eventsWhere$Load", Map.of("titlePrefix", "event 93011"), A, B, C);
            out.put("prefixed", prefixed);
            out.put("prefixedCounts", counts(tx, prefixed, A, B, C));
            out.put("filtered", load(tx, "eventsWhere$Load", Map.of("filter", Map.of("titlePrefix", "event 93012")),
                A, B, C));
            out.put("noted", load(tx, "eventsWhere$Load", Map.of("notePrefix", "stream"), A, B, C));
            out.put("compared", load(tx, "eventsWhere$Load", Map.of("title", "event 930113"), A, B, C));
            var unfiltered = load(tx, "eventsWhere$Load", Map.of(), A, B, C);
            out.put("unfiltered", unfiltered);
            out.put("unfilteredCounts", counts(tx, unfiltered, A, B, C));
            return out;
        });
        var prefixed = (Ran) answers.get("prefixed");
        assertThat(prefixed.statements()).as("one page for every parent, then one Note lookup across them")
            .isEqualTo(2);
        assertThat(prefixed.ids(A)).as("the field's own condition drops the untitled badge; the argument's keeps A's")
            .containsExactly(930111, 930113, 930114);
        assertThat(prefixed.ids(B)).as("an argument's condition, applied inside B's page").isEmpty();
        assertThat(prefixed.ids(C)).isEmpty();
        assertThat(answers.get("prefixedCounts")).as("each count under the same conditions, one statement")
            .isEqualTo(List.of(3, 0, 0, 1));
        var filtered = (Ran) answers.get("filtered");
        assertThat(filtered.ids(A)).as("an input field's condition").isEmpty();
        assertThat(filtered.ids(B)).as("B's titled NOTE; its untitled PLAIN fails the field's condition")
            .containsExactly(930121);
        var noted = (Ran) answers.get("noted");
        assertThat(noted.ids(A)).as("a path argument's condition on the note row the event reaches")
            .containsExactly(930111);
        assertThat(noted.ids(B)).as("B's NOTE has no note row to reach").isEmpty();
        assertThat(((Ran) answers.get("compared")).ids(A)).as("a column compared by an argument")
            .containsExactly(930113);
        assertThat(((Ran) answers.get("compared")).ids(B)).isEmpty();
        var unfiltered = (Ran) answers.get("unfiltered");
        assertThat(unfiltered.ids(A)).containsExactly(930111, 930113, 930114);
        assertThat(unfiltered.ids(B)).containsExactly(930121);
        assertThat(answers.get("unfilteredCounts")).isEqualTo(List.of(3, 1, 0, 1));
    }

    @Test
    void aConditionTakingTheBatchsKeysIsHandedEveryParentsKey() {
        no.sikt.graphitron.rewrite.test.conditions.EventConditionFixtures.RECEIVED.clear();
        var ran = rolledBack(tx -> {
            streams(tx);
            return load(tx, "eventsOfBatch$Load", Map.of("first", 5), A, B);
        });
        assertThat(no.sikt.graphitron.rewrite.test.conditions.EventConditionFixtures.RECEIVED)
            .as("one call, inside the one page statement, handed both streams")
            .singleElement().satisfies(streams -> assertThat(streams).extracting(Record1::value1)
                .containsExactlyInAnyOrder(A, B));
        assertThat(ran.ids(A)).as("A's events, among the batch's streams")
            .containsExactly(930111, 930112, 930113, 930114);
        assertThat(ran.ids(B)).containsExactly(930121, 930123);
    }

    @Test
    void aPathOpeningOnAConditionBackToItsOwnTableIsJoinedFromTheParentsKey() {
        var ran = rolledBack(tx -> {
            streams(tx);
            var loaded = load(tx, "sameStream$Load", Map.of("first", 3), Tables.JTI_EVENT.EVENT_ID, 930111, 930121);
            return new Object[] {loaded, counts(tx, loaded, 930111, 930121)};
        });
        var loaded = (Ran) ran[0];
        assertThat(loaded.statements()).as("one page for every parent").isEqualTo(1);
        assertThat(loaded.ids(930111)).as("every event of the parent's stream, the parent among them")
            .containsExactly(930111, 930112, 930113);
        assertThat(loaded.hasNext(930111)).isTrue();
        assertThat(loaded.ids(930121)).containsExactly(930121, 930122, 930123);
        assertThat(loaded.hasNext(930121)).isFalse();
        assertThat(ran[1]).as("each parent's count, then one grouped statement").isEqualTo(List.of(4, 3, 1));
    }

    @Test
    void aKeyTheParentHoldsTheForeignKeyOfIsBoundAtTheTargetsOwnColumn() {
        var ran = rolledBack(tx -> {
            streams(tx);
            event(tx, 930131, "PLAIN");
            return load(tx, "streams$Load", Map.of("first", 2), Tables.JTI_EVENT.STREAM_ID, A, B, 930131);
        });
        assertThat(ran.statements()).as("one page for every parent").isEqualTo(1);
        assertThat(ran.ids(A, Tables.JTI_EVENT_STREAM.STREAM_ID)).containsExactly(A);
        assertThat(ran.ids(B, Tables.JTI_EVENT_STREAM.STREAM_ID)).containsExactly(B);
        assertThat(ran.ids(930131, Tables.JTI_EVENT_STREAM.STREAM_ID)).as("a key matching no stream has an empty page")
            .isEmpty();
    }

    private static void untitled(DSLContext tx, int id) {
        tx.update(Tables.JTI_EVENT).set(Tables.JTI_EVENT.TITLE, (String) null).where(Tables.JTI_EVENT.EVENT_ID.eq(id))
            .execute();
    }

    /** Every stream's {@code totalCount} of what {@code ran} answered, then how many statements reading them ran. */
    private static List<Integer> counts(DSLContext tx, Ran ran, int... streams) {
        var counted = counting(tx);
        try {
            var context = harness.load(PACKAGE + ".schema.GraphitronContext");
            context.getField("dsl").set(null, counted.dsl());
            var out = new ArrayList<Integer>();
            for (int stream : streams) {
                out.add(((Number) member(ran.connections().get(stream), "totalCount", ran.env())).intValue());
            }
            out.add(counted.statements().get());
            return out;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** What one batch answered, by parent, how many statements it ran, and the environment it ran in. */
    private record Ran(Map<Integer, Object> connections, int statements, DataFetchingEnvironment env) {
        @SuppressWarnings("unchecked")
        List<Record> nodes(int stream) {
            try {
                return (List<Record>) member(connections.get(stream), "nodes");
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }

        List<Integer> ids(int stream) {
            return ids(stream, Tables.JTI_EVENT.EVENT_ID);
        }

        /** A list's records for {@code parent}, as the body answers them. */
        @SuppressWarnings("unchecked")
        List<Record> list(int parent) {
            return (List<Record>) connections.get(parent);
        }

        List<Integer> listIds(int parent) {
            return list(parent).stream().map(r -> r.get(Tables.JTI_EVENT.EVENT_ID)).toList();
        }

        List<Integer> ids(int parent, Field<Integer> key) {
            return nodes(parent).stream().map(r -> r.get(key)).toList();
        }

        List<String> cursors(int stream) {
            try {
                var out = new ArrayList<String>();
                for (var edge : (List<?>) member(connections.get(stream), "edges")) {
                    out.add((String) member(edge, "cursor"));
                }
                return out;
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }

        boolean hasNext(int stream) {
            return pageInfo(stream, "hasNextPage");
        }

        boolean hasPrevious(int stream) {
            return pageInfo(stream, "hasPreviousPage");
        }

        private boolean pageInfo(int stream, String name) {
            try {
                return (Boolean) member(member(connections.get(stream), "pageInfo"), name);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** Calls the keyed page of {@code Stream.events} with one key per stream, in one batch. */
    private static Ran load(DSLContext tx, Map<String, Object> arguments, int... streams) {
        return load(tx, "events$Load", arguments, streams);
    }

    /** Calls the keyed page {@code body} with one key per stream, in one batch. */
    private static Ran load(DSLContext tx, String body, Map<String, Object> arguments, int... streams) {
        return load(tx, body, arguments, Tables.JTI_EVENT_STREAM.STREAM_ID, streams);
    }

    /** Calls the keyed page {@code body} with one key per parent, each the parent's {@code column}, in one batch. */
    private static Ran load(DSLContext tx, String body, Map<String, Object> arguments, Field<Integer> column,
                            int... streams) {
        return load(tx, body, arguments, List.of("edges", "nodes", "pageInfo", "totalCount"), column, streams);
    }

    /** Calls the keyed page {@code body}, the connection's {@code selection} selected, in one batch. */
    private static Ran load(DSLContext tx, String body, Map<String, Object> arguments, List<String> selection,
                            Field<Integer> column, int... streams) {
        var counted = counting(tx);
        var keys = new LinkedHashSet<Record1<Integer>>();
        var byStream = new LinkedHashMap<Integer, Record1<Integer>>();
        for (int stream : streams) {
            var key = DSL.using(SQLDialect.POSTGRES).newRecord(column);
            key.value1(stream);
            keys.add(key);
            byStream.put(stream, key);
        }
        try {
            var context = harness.load(PACKAGE + ".schema.GraphitronContext");
            context.getField("dsl").set(null, tx);
            DataFetchingEnvironment env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
                .arguments(arguments)
                .graphQLContext(GraphQLContext.newContext()
                    .of(context, context.getConstructor().newInstance()).build())
                .selectionSet(selecting(selection)).build();
            var answered = (Map<?, ?>) bodies.get(body).invoke(null, keys, env, counted.dsl());
            var out = new LinkedHashMap<Integer, Object>();
            byStream.forEach((stream, key) -> out.put(stream, answered.get(key)));
            return new Ran(out, counted.statements().get(), env);
        } catch (InvocationTargetException e) {
            throw e.getCause() instanceof RuntimeException r ? r : new IllegalStateException(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Sets the fetched field's selection, each field under its own name, one occurrence per type. */
    private static void select(SelectedField... fields) throws Exception {
        var grouped = new LinkedHashMap<String, List<SelectedField>>();
        for (var field : fields) {
            grouped.computeIfAbsent(field.getResultKey(), key -> new ArrayList<>()).add(field);
        }
        occurrences.getField("SELECTION").set(null, grouped);
    }
}
