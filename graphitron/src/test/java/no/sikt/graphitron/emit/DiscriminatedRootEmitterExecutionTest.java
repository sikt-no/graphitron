package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.WildcardTypeName;
import graphql.GraphQLContext;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import graphql.schema.SelectedField;
import no.sikt.graphitron.command.GlobalCommand;
import no.sikt.graphitron.command.UnitRef;
import no.sikt.graphitron.model.grammar.FacetNaming;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.generators.schema.GraphitronClientExceptionClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ColumnValuesClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.ConnectionHelperClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.FacetsClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.OrderByResultClassGenerator;
import no.sikt.graphitron.rewrite.generators.util.PageInfoClassGenerator;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.tier.ExecutionTier;
import org.jooq.DSLContext;
import org.jooq.ExecuteContext;
import org.jooq.ExecuteListener;
import org.jooq.Record;
import org.jooq.impl.DSL;
import org.jooq.impl.DefaultExecuteListenerProvider;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.lang.model.element.Modifier;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link DiscriminatedRootEmitter}'s bodies, emitted from the store's facts, compiled and called directly
 * against PostgreSQL with the participants' projection units and the selection scaffold stubbed, so the
 * page and its lookups are what is checked: one statement for the page and one per participant on a
 * table of its own with rows on it and a selected field off its own row; a page row of such a
 * participant merged with its row, or with its fields each {@code null} where it has none, and the
 * field the page row answers for it under the name its fetcher reads; a page row of a participant on
 * the shared table kept as it is; rows of a value no participant states left off; one record looked up
 * the same way; and a root whose participants all share the table looking nothing up. A faceted
 * connection's facets count the shared table's rows under the participants' values, so the buckets of
 * its discriminating column sum to its count and a row of a value no participant states is in neither;
 * a facet reached by a step counts the shared table's rows its step reaches. The conditions methods the
 * bodies call are stubbed to filter nothing, so the facets themselves are what is checked. Read over the
 * {@code scenarios/discriminated-root-lookups} fact document. Each test writes its rows in a
 * transaction that is rolled back, in an id range of its own, and reads only those back.
 */
@ExecutionTier
class DiscriminatedRootEmitterExecutionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "discriminatedroot";
    private static final String DOCUMENT = "scenarios/discriminated-root-lookups";

    private static final RootReadEmitter.Names NAMES = new RootReadEmitter.Names() {
        @Override
        public String launcherMethod(String parentType, String fieldName) {
            return fieldName;
        }

        @Override
        public String orderByHelper(String parentType, String fieldName) {
            return fieldName + "OrderBy";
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
        public ClassName orderByResult() {
            return ClassName.get(PACKAGE + ".util", "OrderByResult");
        }

        @Override
        public String outputPackage() {
            return PACKAGE;
        }
    };

    private static Map<String, RootReadEmitter.Rendered> rendered;
    private static EmittedCodeHarness harness;
    private static Map<String, Method> bodies;
    private static Class<?> occurrences;

    @BeforeAll
    static void emit() throws Exception {
        var read = FACTS.read(DOCUMENT, graph -> new Read(RootQuery.read(graph.handle()),
            OrderMethodQuery.read(graph.handle()), ConnectionsQuery.read(graph.handle()),
            ConnectionsQuery.byField(graph.handle())));
        rendered = new LinkedHashMap<>();
        var host = TypeSpec.classBuilder("Bodies").addModifiers(Modifier.PUBLIC);
        var conditions = TypeSpec.classBuilder("Conditions").addModifiers(Modifier.PUBLIC);
        for (var field : List.of("events", "ledger", "contents", "eventsFaceted", "contentsFaceted")) {
            var root = (RootQuery.Emitted) read.roots().get("Query." + field);
            assertThat(DiscriminatedPageQuery.admits(root)).as(field).isTrue();
            var connection = root.pageSize() == null ? null : read.byField().at("Query", field);
            var render = RootReadEmitter.render(root, NAMES, connection);
            rendered.put(field, render);
            host.addMethod(render.body());
            render.helpers().forEach(host::addMethod);
            if (root.faceted()) {
                conditions.addMethod(conditionStub(root, NAMES.conditionMethod("Query", field)));
                conditions.addMethod(conditionStub(root, NAMES.facetBaseConditionMethod("Query", field)));
                for (var facet : root.facets()) {
                    conditions.addMethod(conditionStub(root, NAMES.facetConditionMethod("Query", field, facet.name())));
                }
            }
        }
        var units = new ArrayList<JavaFile>();
        units.add(JavaFile.builder(PACKAGE, host.build()).build());
        units.add(JavaFile.builder(PACKAGE, conditions.build()).build());
        units.add(JavaFile.builder(PACKAGE + ".schema", errorRouterStub()).build());
        var runtime = new ConnectionsEmitter.Runtime(
            ClassName.get(PACKAGE + ".util", PageInfoClassGenerator.CLASS_NAME),
            ClassName.get(PACKAGE + ".util", FacetsClassGenerator.CLASS_NAME),
            ClassName.get(PACKAGE + ".schema", "ErrorRouter"));
        for (var spec : ConnectionsEmitter.emit(read.shapes(), PACKAGE, runtime)) {
            units.add(JavaFile.builder(PACKAGE + ".util", spec).build());
        }
        for (var spec : FacetsClassGenerator.generate(facetsCommand(read.shapes(), read.byField()), PACKAGE)) {
            units.add(JavaFile.builder(PACKAGE + ".util", spec).build());
        }
        units.add(JavaFile.builder(PACKAGE, selectionStub()).build());
        for (var type : List.of("Plain", "Note", "Badge", "Memo", "FilmContent", "ShortContent")) {
            units.add(JavaFile.builder(PACKAGE, projectionStub(type)).build());
        }
        // The orders units the bodies in their default order call, the carrier those return, and the
        // runtime the carrier is written against.
        units.addAll(OrderMethodEmitter.render(read.orders(), PACKAGE, PACKAGE + ".util"));
        int arity = read.orders().stream().mapToInt(OrderMethodEmitter::arity).max().orElseThrow();
        units.add(JavaFile.builder(PACKAGE + ".util", OrderedEmitter.render(arity, NAMES.connectionHelper())).build());
        units.add(JavaFile.builder(PACKAGE + ".schema", contextStub()).build());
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
        var dir = Files.createTempDirectory("discriminatedroot");
        var files = new ArrayList<Path>();
        for (var unit : units) {
            files.add(unit.writeToPath(dir));
        }
        harness = EmittedCodeHarness.compileFilesStrictly(files);
        bodies = Arrays.stream(harness.load(PACKAGE + ".Bodies").getDeclaredMethods())
            .collect(Collectors.toMap(Method::getName, Function.identity()));
        occurrences = harness.load(PACKAGE + ".SelectionOccurrences");
    }

    private record Read(Map<String, RootQuery.Result> roots, List<OrderMethodQuery.Order> orders,
                        ConnectionsQuery.Shapes shapes, ConnectionsQuery.FieldConnections byField) {}

    /** A conditions method the bodies call, filtering nothing, taking what the root's condition takes. */
    private static MethodSpec conditionStub(RootQuery.Emitted root, String name) {
        var method = MethodSpec.methodBuilder(name).addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(ClassName.get("org.jooq", "Condition"))
            .addParameter(ParameterizedTypeName.get(ClassName.get("org.jooq", "Table"),
                WildcardTypeName.subtypeOf(Object.class)), "table")
            .addParameter(ParameterizedTypeName.get(ClassName.get(Map.class), ClassName.get(String.class),
                ClassName.get(Object.class)), "arguments");
        if (root.condition().takesContext()) {
            method.addParameter(DataFetchingEnvironment.class, "env");
        }
        if (root.condition().takesSession()) {
            method.addParameter(DSLContext.class, "dsl");
        }
        return method.addStatement("return $T.noCondition()", DSL.class).build();
    }

    /** The router a faceted connection's registration routes a failure through, with the one member it calls. */
    static TypeSpec errorRouterStub() {
        return TypeSpec.classBuilder("ErrorRouter").addModifiers(Modifier.PUBLIC)
            .addMethod(MethodSpec.methodBuilder("surfaceClientErrorOrRedact")
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(Object.class)
                .addParameter(Throwable.class, "thrown")
                .addParameter(DataFetchingEnvironment.class, "env")
                .addStatement("return null")
                .build())
            .build();
    }

    /**
     * The facets records the connections build, a component per facet each faceted field surfaces, each
     * naming the value record its buckets are, as the generator's plan reads them off the store.
     */
    private static GlobalCommand.Facets facetsCommand(ConnectionsQuery.Shapes shapes,
                                                      ConnectionsQuery.FieldConnections byField) {
        var facetsTypeNames = new java.util.HashMap<String, String>();
        shapes.connections().stream().filter(c -> c.facetsTypeName() != null)
            .forEach(c -> facetsTypeNames.put(c.typeName(), c.facetsTypeName()));
        var records = new ArrayList<GlobalCommand.FacetsRecord>();
        var valueTypes = new java.util.TreeSet<String>();
        for (var connection : byField.byCoordinate().values()) {
            if (!connection.faceted()) {
                continue;
            }
            var components = new ArrayList<GlobalCommand.FacetComponent>();
            for (var facet : connection.facets()) {
                var valueType = FacetNaming.facetValueTypeName(facet.valueTypeName(), facet.valueNullable());
                valueTypes.add(valueType);
                components.add(new GlobalCommand.FacetComponent(facet.name(), valueType));
            }
            records.add(new GlobalCommand.FacetsRecord(facetsTypeNames.get(connection.connectionTypeName()),
                components));
        }
        return new GlobalCommand.Facets(new UnitRef(PACKAGE + ".util", FacetsClassGenerator.CLASS_NAME),
            List.copyOf(valueTypes), records);
    }

    /** The request context the connection helper reads its statement's {@code DSLContext} off, unread here. */
    static TypeSpec contextStub() {
        return TypeSpec.classBuilder("GraphitronContext").addModifiers(Modifier.PUBLIC)
            .addField(DSLContext.class, "dsl", Modifier.PUBLIC, Modifier.STATIC)
            .addMethod(MethodSpec.methodBuilder("getDslContext").addModifiers(Modifier.PUBLIC)
                .returns(DSLContext.class).addParameter(DataFetchingEnvironment.class, "env")
                .addStatement("return dsl").build())
            .build();
    }

    @AfterAll
    static void close() {
        if (harness != null) harness.close();
    }

    @BeforeEach
    void reset() throws Exception {
        projected().clear();
        select();
    }

    @Test
    void thePageLooksUpEachParticipantOnATableOfItsOwnOnceAndMergesItsRows() throws Exception {
        select(selected("title", "Plain"), selected("title", "Note"), selected("note", "Note"),
            selected("badge", "Badge"));
        var ran = rolledBack(tx -> {
            event(tx, 930001, "NOTE");
            event(tx, 930002, "BADGE");
            event(tx, 930003, "PLAIN");
            event(tx, 930004, "NOTE");
            event(tx, 930005, "OTHER");
            tx.insertInto(Tables.JTI_EVENT_NOTE, Tables.JTI_EVENT_NOTE.EVENT_ID, Tables.JTI_EVENT_NOTE.EVENT_KIND,
                    Tables.JTI_EVENT_NOTE.NOTE)
                .values(930001, "NOTE", "first note").execute();
            tx.insertInto(Tables.JTI_EVENT_BADGE, Tables.JTI_EVENT_BADGE.JTI_EVENT_BADGE_ID,
                    Tables.JTI_EVENT_BADGE.EVENT_ID, Tables.JTI_EVENT_BADGE.EVENT_KIND, Tables.JTI_EVENT_BADGE.BADGE)
                .values(940002, 930002, "BADGE", "gold").execute();
            return call(tx, "events");
        });
        assertThat(ran.statements()).as("the page, and one lookup for Note and one for Badge").isEqualTo(3);
        var byId = byEventId(ran.rows());
        assertThat(byId.keySet()).as("a value no participant states is on no page")
            .containsExactlyInAnyOrder(930001, 930002, 930003, 930004);
        assertThat(byId.get(930001).get("__discriminator__")).isEqualTo("NOTE");
        assertThat(byId.get(930001).get("note")).isEqualTo("first note");
        assertThat(byId.get(930001).get("event_kind")).as("the participant's own row, merged in").isEqualTo("NOTE");
        assertThat(pageAnswered(byId.get(930001), "title")).as("read off the page row under its fetcher's name")
            .isEqualTo("event 930001");
        assertThat(byId.get(930004).field("note")).as("a note with no row of its own still has the field")
            .isNotNull();
        assertThat(byId.get(930004).get("note")).isNull();
        assertThat(byId.get(930004).get(Tables.JTI_EVENT_NOTE.EVENT_ID))
            .as("a key the join pairs with the base's is the page's to answer, row or no row").isEqualTo(930004);
        assertThat(pageAnswered(byId.get(930004), "title")).isEqualTo("event 930004");
        assertThat(byId.get(930002).get("badge")).isEqualTo("gold");
        assertThat(byId.get(930003).get("__discriminator__")).isEqualTo("PLAIN");
        assertThat(byId.get(930003).get(Tables.JTI_EVENT.TITLE)).as("the shared table's row, as the page read it")
            .isEqualTo("event 930003");
        assertThat(projected()).as("each lookup projects its own fields, not the page's").contains(
            "Note:[note]", "Badge:[badge]");
    }

    @Test
    void aSelectionThePageAnswersWholeRunsTheOneStatement() throws Exception {
        select(selected("title", "Note"), selected("title", "Badge"), selected("eventId", "Note"),
            selected("__typename", "Note"), selected("__typename", "Badge"));
        var ran = rolledBack(tx -> {
            event(tx, 930011, "NOTE");
            event(tx, 930012, "BADGE");
            return call(tx, "events");
        });
        assertThat(ran.statements()).isEqualTo(1);
        var byId = byEventId(ran.rows());
        assertThat(pageAnswered(byId.get(930011), "title")).isEqualTo("event 930011");
        assertThat(pageAnswered(byId.get(930012), "title")).isEqualTo("event 930012");
    }

    @Test
    void aParticipantWithNoSelectedFieldOffItsOwnRowIsNotLookedUp() throws Exception {
        select(selected("badge", "Badge"), selected("title", "Plain"));
        var ran = rolledBack(tx -> {
            event(tx, 930021, "PLAIN");
            event(tx, 930022, "BADGE");
            tx.insertInto(Tables.JTI_EVENT_BADGE, Tables.JTI_EVENT_BADGE.JTI_EVENT_BADGE_ID,
                    Tables.JTI_EVENT_BADGE.EVENT_ID, Tables.JTI_EVENT_BADGE.EVENT_KIND, Tables.JTI_EVENT_BADGE.BADGE)
                .values(940022, 930022, "BADGE", "silver").execute();
            return call(tx, "events");
        });
        assertThat(ran.statements()).as("the page and Badge's lookup; nothing selected off Note's own row")
            .isEqualTo(2);
        assertThat(byEventId(ran.rows()).get(930022).get("badge")).isEqualTo("silver");
    }

    @Test
    void oneRecordIsLookedUpAsAPageOfOne() throws Exception {
        select(selected("memo", "Memo"), selected("amount", "Memo"));
        var ran = rolledBack(tx -> {
            event(tx, 930031, "MEMO");
            tx.insertInto(Tables.JTI_LEDGER, Tables.JTI_LEDGER.LEDGER_ID, Tables.JTI_LEDGER.LEDGER_KIND,
                    Tables.JTI_LEDGER.AMOUNT)
                .values(930031, "MEMO", new java.math.BigDecimal("12.50")).execute();
            tx.insertInto(Tables.JTI_EVENT_MEMO, Tables.JTI_EVENT_MEMO.EVENT_ID, Tables.JTI_EVENT_MEMO.EVENT_KIND,
                    Tables.JTI_EVENT_MEMO.MEMO)
                .values(930031, "MEMO", "only memo").execute();
            return callOne(tx, "ledger");
        });
        assertThat(ran.statements()).isEqualTo(2);
        assertThat(ran.rows()).hasSize(1);
        assertThat(ran.rows().get(0).get("memo")).isEqualTo("only memo");
        assertThat(pageAnswered(ran.rows().get(0), "amount")).isEqualTo(new java.math.BigDecimal("12.50"));
        assertThat(projected()).as("the amount is the page's to answer").containsExactly("Memo:[memo]");
        var none = rolledBack(tx -> callOne(tx, "ledger"));
        assertThat(none.statements()).as("no row, no lookup").isEqualTo(1);
        assertThat(none.rows()).containsOnlyNulls();
    }

    @Test
    void aRootWhoseParticipantsAllShareTheTableLooksNothingUp() throws Exception {
        assertThat(rendered.get("contents").helpers()).isEmpty();
        select(selected("title", "FilmContent"), selected("title", "ShortContent"));
        var ran = rolledBack(tx -> call(tx, "contents"));
        assertThat(ran.statements()).isEqualTo(1);
        assertThat(ran.rows()).isNotEmpty()
            .extracting(r -> r.get("__discriminator__")).allMatch(value -> Set.of("FILM", "SHORT").contains(value));
    }

    @Test
    void aFacetedRootsDiscriminatingColumnBucketsSumToItsCountAndAValueNoParticipantStatesIsInNoBucket() {
        var read = rolledBack(tx -> {
            event(tx, 930041, "NOTE");
            event(tx, 930042, "PLAIN");
            event(tx, 930043, "OTHER");
            tx.insertInto(Tables.JTI_EVENT_NOTE, Tables.JTI_EVENT_NOTE.EVENT_ID, Tables.JTI_EVENT_NOTE.EVENT_KIND,
                    Tables.JTI_EVENT_NOTE.NOTE)
                .values(930041, "NOTE", "faceted note").execute();
            return faceted(tx, "eventsFaceted", Tables.JTI_EVENT,
                Tables.JTI_EVENT.EVENT_KIND.in("PLAIN", "NOTE", "BADGE"), "kind", "note");
        });
        assertThat(read.totalCount()).as("the rows under the participants' values").isEqualTo(read.expected());
        var kinds = read.buckets().get("kind");
        assertThat(kinds.keySet()).as("a value no participant states is in no bucket")
            .isSubsetOf("PLAIN", "NOTE", "BADGE").contains("PLAIN", "NOTE");
        assertThat(kinds.values().stream().mapToInt(Integer::intValue).sum())
            .as("the discriminating column's buckets sum to the count").isEqualTo(read.totalCount());
        assertThat(read.buckets().get("note")).as("a facet reached through the step to the note")
            .containsEntry("faceted note", 1);
    }

    @Test
    void aFacetedRootWhoseParticipantsShareTheTableBucketsItsRowsUnderTheirValues() {
        var read = rolledBack(tx -> faceted(tx, "contentsFaceted", Tables.CONTENT,
            Tables.CONTENT.CONTENT_TYPE.in(no.sikt.graphitron.rewrite.test.jooq.public_.enums.ContentKind.FILM,
                no.sikt.graphitron.rewrite.test.jooq.public_.enums.ContentKind.SHORT), "contentType"));
        assertThat(read.totalCount()).isEqualTo(read.expected()).isPositive();
        var types = read.buckets().get("contentType");
        assertThat(types.keySet()).as("a value no participant states is in no bucket")
            .containsExactlyInAnyOrder("FILM", "SHORT");
        assertThat(types.values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(read.totalCount());
    }

    /** A faceted root's count, the count it is expected to equal, and its buckets by facet, by value. */
    private record Faceted(int totalCount, int expected, Map<String, Map<Object, Integer>> buckets) {}

    /**
     * Calls the faceted root {@code name} on {@code tx}, reading its count and the named facets off the
     * connection it builds, and the rows of {@code table} under {@code known} for the count to equal.
     */
    private static Faceted faceted(DSLContext tx, String name, org.jooq.Table<?> table, org.jooq.Condition known,
                                   String... facets) {
        try {
            var context = harness.load(PACKAGE + ".schema.GraphitronContext");
            context.getField("dsl").set(null, tx);
            var selected = new ArrayList<String>(List.of("edges"));
            selected.addAll(List.of(facets));
            DataFetchingEnvironment env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
                .graphQLContext(GraphQLContext.newContext()
                    .of(context, context.getConstructor().newInstance()).build())
                .selectionSet(selecting(selected)).build();
            var connection = bodies.get(name).invoke(null, tx, env);
            int count = ((Number) member(connection, "totalCount", env)).intValue();
            var record = member(connection, "facets", env);
            var buckets = new LinkedHashMap<String, Map<Object, Integer>>();
            for (var facet : facets) {
                var values = new LinkedHashMap<Object, Integer>();
                for (var bucket : (List<?>) member(record, FacetsClassGenerator.memberName(facet))) {
                    values.put(String.valueOf(member(bucket, "value")), (Integer) member(bucket, "count"));
                }
                buckets.put(facet, values);
            }
            return new Faceted(count, tx.fetchCount(table, known), buckets);
        } catch (InvocationTargetException e) {
            throw e.getCause() instanceof RuntimeException r ? r : new IllegalStateException(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    static Object member(Object target, String name, Object... args) throws ReflectiveOperationException {
        for (Method m : target.getClass().getMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == args.length) {
                m.setAccessible(true);
                return m.invoke(target, args);
            }
        }
        throw new AssertionError(target.getClass().getSimpleName() + " has no member " + name);
    }

    /** A selection on the connection of the fields named, as {@code readsPage} and the facets read it. */
    static graphql.schema.DataFetchingFieldSelectionSet selecting(List<String> names) {
        var fields = names.stream().map(name -> (SelectedField) Proxy.newProxyInstance(
            SelectedField.class.getClassLoader(), new Class<?>[] {SelectedField.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getName", "getResultKey" -> name;
                case "toString" -> name;
                default -> null;
            })).toList();
        return (graphql.schema.DataFetchingFieldSelectionSet) Proxy.newProxyInstance(
            graphql.schema.DataFetchingFieldSelectionSet.class.getClassLoader(),
            new Class<?>[] {graphql.schema.DataFetchingFieldSelectionSet.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getImmediateFields", "getFields" -> fields;
                case "contains", "containsAnyOf", "containsAllOf" -> true;
                default -> null;
            });
    }

    private static Map<Integer, Record> byEventId(List<Record> rows) {
        var out = new LinkedHashMap<Integer, Record>();
        // Only this class's rows, written in its own range: the fixture may hold rows of its own.
        rows.stream().filter(r -> r.get(Tables.JTI_EVENT.EVENT_ID) >= 930000 && r.get(Tables.JTI_EVENT.EVENT_ID) < 940000)
            .forEach(r -> out.put(r.get(Tables.JTI_EVENT.EVENT_ID), r));
        return out;
    }

    /** The value a merged row answers {@code field} with under a result-key name, as a fetcher reads it. */
    private static Object pageAnswered(Record row, String field) {
        var named = Arrays.stream(row.fields())
            .filter(f -> f.getName().startsWith("__rk_") && f.getName().endsWith(field)).toList();
        assertThat(named).as("one field named for " + field + " by its result key").hasSize(1);
        return row.get(named.get(0));
    }

    static void event(DSLContext tx, int id, String kind) {
        tx.insertInto(Tables.JTI_EVENT, Tables.JTI_EVENT.EVENT_ID, Tables.JTI_EVENT.EVENT_KIND, Tables.JTI_EVENT.TITLE)
            .values(id, kind, "event " + id).execute();
    }

    /** What one body answered, and how many statements it ran. */
    private record Ran(List<Record> rows, int statements) {}

    /** A throw that rolls a test's writes back, carrying what it read. */
    private static final class RolledBack extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final transient Object result;

        RolledBack(Object result) {
            super(null, null, false, false);
            this.result = result;
        }
    }

    @SuppressWarnings("unchecked")
    static <T> T rolledBack(Function<DSLContext, T> body) {
        try {
            TestDatabase.dsl().transaction(configuration -> {
                throw new RolledBack(body.apply(DSL.using(configuration)));
            });
        } catch (RolledBack e) {
            return (T) e.result;
        }
        throw new AssertionError("the transaction was not rolled back");
    }

    @SuppressWarnings("unchecked")
    private static Ran call(DSLContext tx, String name) {
        var counted = counting(tx);
        return new Ran((List<Record>) invoke(name, counted.dsl()), counted.statements().get());
    }

    private static Ran callOne(DSLContext tx, String name) {
        var counted = counting(tx);
        var one = (Record) invoke(name, counted.dsl());
        var rows = new ArrayList<Record>();
        rows.add(one);
        return new Ran(rows, counted.statements().get());
    }

    record Counted(DSLContext dsl, AtomicInteger statements) {}

    static Counted counting(DSLContext tx) {
        var statements = new AtomicInteger();
        ExecuteListener listener = new ExecuteListener() {
            @Override
            public void executeStart(ExecuteContext ctx) {
                statements.incrementAndGet();
            }
        };
        return new Counted(DSL.using(tx.configuration().derive(new DefaultExecuteListenerProvider(listener))),
            statements);
    }

    private static Object invoke(String name, DSLContext dsl) {
        DataFetchingEnvironment env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment().build();
        try {
            return bodies.get(name).invoke(null, dsl, env);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        } catch (InvocationTargetException e) {
            throw e.getCause() instanceof RuntimeException r ? r : new IllegalStateException(e.getCause());
        }
    }

    @SuppressWarnings("unchecked")
    private static List<String> projected() throws Exception {
        return (List<String>) occurrences.getField("PROJECTED").get(null);
    }

    /** Sets the fetched field's selection, each field under its own name, one occurrence per type. */
    private static void select(SelectedField... fields) throws Exception {
        var grouped = new LinkedHashMap<String, List<SelectedField>>();
        for (var field : fields) {
            grouped.computeIfAbsent(field.getResultKey(), key -> new ArrayList<>()).add(field);
        }
        occurrences.getField("SELECTION").set(null, grouped);
    }

    /** A selected field of {@code name} on {@code type}, as graphql-java hands one over. */
    static SelectedField selected(String name, String type) {
        return (SelectedField) Proxy.newProxyInstance(SelectedField.class.getClassLoader(),
            new Class<?>[] {SelectedField.class}, (proxy, method, args) -> switch (method.getName()) {
                case "getName", "getResultKey" -> name;
                case "getObjectTypeNames" -> List.of(type);
                case "toString" -> type + "." + name;
                default -> null;
            });
    }

    /**
     * The selection helper the bodies call: {@code ownFields} hands back the selection a test set, and
     * {@code restrictTo} keeps the occurrences on the type, as the generated one does. Each projection
     * records the names it was handed in {@code PROJECTED}.
     */
    static TypeSpec selectionStub() {
        TypeName fieldList = ParameterizedTypeName.get(ClassName.get(List.class), ClassName.get(SelectedField.class));
        TypeName grouped = ParameterizedTypeName.get(ClassName.get(Map.class), ClassName.get(String.class), fieldList);
        TypeName strings = ParameterizedTypeName.get(ClassName.get(List.class), ClassName.get(String.class));
        TypeName stringSet = ParameterizedTypeName.get(ClassName.get(Set.class), ClassName.get(String.class));
        return TypeSpec.classBuilder("SelectionOccurrences").addModifiers(Modifier.PUBLIC)
            .addField(FieldSpec.builder(grouped, "SELECTION", Modifier.PUBLIC, Modifier.STATIC)
                .initializer("$T.of()", Map.class).build())
            .addField(FieldSpec.builder(strings, "PROJECTED", Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
                .initializer("new $T<>()", ArrayList.class).build())
            .addMethod(MethodSpec.methodBuilder("ownFields").addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(grouped)
                .addParameter(ClassName.get("graphql.schema", "DataFetchingFieldSelectionSet"), "set")
                .addStatement("return SELECTION").build())
            .addMethod(MethodSpec.methodBuilder("connectionNodes").addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(grouped)
                .addParameter(ClassName.get("graphql.schema", "DataFetchingFieldSelectionSet"), "set")
                .addStatement("return SELECTION").build())
            .addMethod(MethodSpec.methodBuilder("restrictTo").addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(grouped)
                .addParameter(grouped, "selection")
                .addParameter(String.class, "type")
                .addParameter(stringSet, "shared")
                .addStatement("return restrictTo(selection, type)").build())
            .addMethod(MethodSpec.methodBuilder("restrictTo").addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(grouped)
                .addParameter(grouped, "selection")
                .addParameter(String.class, "type")
                .addStatement("$T result = new $T<>()", grouped, LinkedHashMap.class)
                .beginControlFlow("for ($T.Entry<$T, $T> entry : selection.entrySet())", Map.class, String.class,
                    fieldList)
                .addStatement("$T kept = entry.getValue().stream().filter(f -> f.getObjectTypeNames().contains(type))"
                    + ".toList()", fieldList)
                .addStatement("if (!kept.isEmpty()) result.put(entry.getKey(), kept)")
                .endControlFlow()
                .addStatement("return result").build())
            .build();
    }

    /** A participant's projection unit: records the names it is handed and selects every column of its table. */
    private static TypeSpec projectionStub(String type) {
        return projectionStub(PACKAGE, type);
    }

    /** {@link #projectionStub(String)}, recording into the selection helper of {@code pkg}. */
    static TypeSpec projectionStub(String pkg, String type) {
        TypeName fieldList = ParameterizedTypeName.get(ClassName.get(List.class), ClassName.get(SelectedField.class));
        TypeName fields = ParameterizedTypeName.get(ClassName.get(List.class),
            ParameterizedTypeName.get(ClassName.get("org.jooq", "Field"), WildcardTypeName.subtypeOf(Object.class)));
        return TypeSpec.classBuilder(type).addModifiers(Modifier.PUBLIC)
            .addMethod(MethodSpec.methodBuilder("$project").addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(fields)
                .addParameter(ParameterizedTypeName.get(ClassName.get(Map.class), ClassName.get(String.class), fieldList),
                    "selection")
                .addParameter(ParameterizedTypeName.get(ClassName.get("org.jooq", "Table"),
                    WildcardTypeName.subtypeOf(Object.class)), "table")
                .addParameter(ClassName.get(DataFetchingEnvironment.class), "env")
                .addParameter(ClassName.get("org.jooq", "Condition"), "rowGate")
                .addStatement("$T.PROJECTED.add($S + \":\" + selection.keySet())",
                    ClassName.get(pkg, "SelectionOccurrences"), type)
                .addStatement("return $T.asList(table.fields())", Arrays.class)
                .build())
            .build();
    }
}
