package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.WildcardTypeName;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import graphql.schema.SelectedField;
import no.sikt.graphitron.model.test.FactGraphs;
import no.sikt.graphitron.rewrite.test.compile.EmittedCodeHarness;
import no.sikt.graphitron.rewrite.test.db.TestDatabase;
import no.sikt.graphitron.rewrite.test.jooq.public_.Tables;
import no.sikt.graphitron.rewrite.test.jooq.public_.enums.SubjectKind;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.JtiEventRecord;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.JtiLedgerRecord;
import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.JtiSubjectRecord;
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
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The joined-table participant lookup, emitted from the store's facts and called directly against
 * PostgreSQL, the participants' projection units stubbed so the lookup itself is what is checked:
 * each page row gets the participant row it specialises at its own position, a null page row or one
 * with no participant row a null, the key read off the page row's base columns whether it is the
 * participant table's primary key, a unique key beside a surrogate primary key, or a composite key
 * over an enum column; a participant on two bases looks up by the key its join to each covers; only
 * the selected fields not read off the page row are projected, and a selection of page-resident
 * fields alone runs no statement.
 *
 * <p>Note, Badge and Memo are read over the {@code defects/participant-field-residence} fact
 * document, whose one defect is another participant's and which holds the near misses of page
 * residence beside them; AppAccount over {@code scenarios/participant-detail-join}. The rows each
 * test reads are written in a transaction that is rolled back, under ids the fixture's seed rows do
 * not take.
 */
@ExecutionTier
class ParticipantLookupExecutionTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    private static final String PACKAGE = "participantlookup";
    private static final String RESIDENCE = "defects/participant-field-residence";
    private static final String JOIN = "scenarios/participant-detail-join";

    private static Map<String, ParticipantLookupQuery.Row> rows;
    private static EmittedCodeHarness harness;
    private static Map<String, Method> lookups;
    private static Class<?> occurrences;

    @BeforeAll
    static void emit() throws Exception {
        rows = new LinkedHashMap<>();
        var read = new ArrayList<ParticipantLookupQuery.Row>();
        read.addAll(FACTS.read(RESIDENCE, graph -> ParticipantLookupQuery.read(graph.handle())));
        read.addAll(FACTS.read(JOIN, graph -> ParticipantLookupQuery.read(graph.handle())));
        for (var row : read) {
            rows.put(row.participantType() + "@" + row.base().sqlName(), row);
        }
        var selection = ClassName.get(PACKAGE, "SelectionOccurrences");
        var host = TypeSpec.classBuilder("Lookups").addModifiers(Modifier.PUBLIC);
        var units = new HashMap<String, TypeSpec>();
        for (var key : List.of("Note@jti_event", "Badge@jti_event", "Memo@jti_event", "Memo@jti_ledger",
                "AppAccount@jti_subject")) {
            var row = rows.get(key);
            units.putIfAbsent(PACKAGE + "." + row.participantType(), projectionStub(row.participantType()));
            host.addMethod(ParticipantLookupEmitter.participantLookup(row, methodName(key),
                ClassName.get(PACKAGE, row.participantType()), selection, ProjectionCalls.SelectionScope.OWN_FIELDS));
        }
        units.put(PACKAGE + ".Lookups", host.build());
        units.put(PACKAGE + ".SelectionOccurrences", selectionStub());
        harness = EmittedCodeHarness.compileStrictly(units);
        lookups = Arrays.stream(harness.load(PACKAGE + ".Lookups").getDeclaredMethods())
            .collect(Collectors.toMap(Method::getName, Function.identity()));
        occurrences = harness.load(PACKAGE + ".SelectionOccurrences");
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

    private static String methodName(String key) {
        var at = key.indexOf('@');
        return Character.toLowerCase(key.charAt(0)) + key.substring(1, at) + "On"
            + Arrays.stream(key.substring(at + 1).split("_")).map(part -> Character.toUpperCase(part.charAt(0))
                + part.substring(1)).collect(Collectors.joining());
    }

    @Test
    void eachJoinIsReadWithItsKeyPairedToTheBaseAndItsPageResidentNames() {
        assertThat(rows.keySet()).contains("Note@jti_event", "Badge@jti_event", "Memo@jti_event",
            "Memo@jti_ledger", "AppAccount@jti_subject");
        assertThat(pairs("Note@jti_event")).as("every column of the composite foreign key, not only the primary key it covers")
            .containsExactly("event_id=event_id", "event_kind=event_kind");
        assertThat(rows.get("Badge@jti_event").joinConstraint()).isEqualTo("jti_event_badge_event_fk");
        assertThat(pairs("Badge@jti_event")).as("the foreign key's columns, whichever keys they cover")
            .containsExactly("event_id=event_id", "event_kind=event_kind");
        assertThat(pairs("Memo@jti_ledger")).as("filled from the other base's key by the other join")
            .containsExactly("event_id=ledger_id");
        assertThat(pairs("AppAccount@jti_subject")).as("a composite key, in key order")
            .containsExactly("jti_subject_id=jti_subject_id", "subject_kind=subject_kind");
        assertThat(rows.get("Note@jti_event").pageResidentFieldNames()).containsExactly("eventKind", "title");
        assertThat(rows.get("Memo@jti_event").pageResidentFieldNames()).containsExactly("eventKind", "ledgerId", "title");
        assertThat(rows.get("Memo@jti_ledger").pageResidentFieldNames()).containsExactly("amount", "ledgerId");
        assertThat(rows.get("Badge@jti_event").pageResidentFieldNames()).containsExactly("eventKind", "title");
    }

    @Test
    void eachPositionGetsItsParticipantRowInThePagesOrder() throws Exception {
        select(selected("title", "Note"), selected("note", "Note"));
        var ran = rolledBack(tx -> {
            event(tx, 910001, "NOTE");
            event(tx, 910002, "NOTE");
            event(tx, 910003, "NOTE");
            tx.insertInto(Tables.JTI_EVENT_NOTE, Tables.JTI_EVENT_NOTE.EVENT_ID, Tables.JTI_EVENT_NOTE.EVENT_KIND,
                    Tables.JTI_EVENT_NOTE.NOTE)
                .values(910001, "NOTE", "first").values(910003, "NOTE", "third").execute();
            var page = new ArrayList<JtiEventRecord>();
            page.add(eventRow(910003, "NOTE"));
            page.add(null);
            page.add(eventRow(910002, "NOTE"));
            page.add(eventRow(910001, "NOTE"));
            return call(tx, "noteOnJtiEvent", page);
        });
        assertThat(ran.statements()).as("one lookup for the page").isEqualTo(1);
        assertThat(ran.rows()).hasSize(4);
        assertThat(ran.rows().get(0).get("note")).isEqualTo("third");
        assertThat(ran.rows().get(1)).as("a null page row").isNull();
        assertThat(ran.rows().get(2)).as("a page row with no participant row").isNull();
        assertThat(ran.rows().get(3).get("note")).isEqualTo("first");
        assertThat(projected()).as("the page-resident title is the page's to answer").containsExactly("Note:[note]");
    }

    @Test
    void aPageRowIsMatchedOnEveryColumnOfTheForeignKey() throws Exception {
        // jti_event_note_event_fk is (event_id, event_kind) and covers the primary key event_id alone. A
        // page row sharing a note's event_id but not its event_kind is another base row, which that note
        // does not specialise, so it gets no participant row: matching on the covered key alone would
        // hand it the note's fields.
        select(selected("note", "Note"));
        var ran = rolledBack(tx -> {
            event(tx, 910041, "NOTE");
            tx.insertInto(Tables.JTI_EVENT_NOTE, Tables.JTI_EVENT_NOTE.EVENT_ID, Tables.JTI_EVENT_NOTE.EVENT_KIND,
                    Tables.JTI_EVENT_NOTE.NOTE)
                .values(910041, "NOTE", "the note's own").execute();
            return call(tx, "noteOnJtiEvent", List.of(eventRow(910041, "MEMO"), eventRow(910041, "NOTE")));
        });
        assertThat(ran.statements()).isEqualTo(1);
        assertThat(ran.rows().get(0)).as("the other base row the event_id alone would reach").isNull();
        assertThat(ran.rows().get(1).get("note")).isEqualTo("the note's own");
    }

    @Test
    void aParticipantIsLookedUpByTheUniqueKeyItsJoinCovers() throws Exception {
        select(selected("badge", "Badge"));
        var ran = rolledBack(tx -> {
            event(tx, 910011, "BADGE");
            event(tx, 910012, "BADGE");
            tx.insertInto(Tables.JTI_EVENT_BADGE, Tables.JTI_EVENT_BADGE.JTI_EVENT_BADGE_ID,
                    Tables.JTI_EVENT_BADGE.EVENT_ID, Tables.JTI_EVENT_BADGE.EVENT_KIND, Tables.JTI_EVENT_BADGE.BADGE)
                .values(920012, 910011, "BADGE", "gold").values(920011, 910012, "BADGE", "silver").execute();
            return call(tx, "badgeOnJtiEvent", List.of(eventRow(910012, "BADGE"), eventRow(910011, "BADGE")));
        });
        assertThat(ran.rows()).extracting(r -> r.get("badge")).containsExactly("silver", "gold");
        assertThat(ran.rows()).extracting(r -> r.get("jti_event_badge_id")).as("not by the surrogate key")
            .containsExactly(920011, 920012);
    }

    @Test
    void aParticipantOnTwoBasesIsLookedUpFromEachByItsJoinThere() throws Exception {
        select(selected("title", "Memo"), selected("amount", "Memo"), selected("memo", "Memo"));
        var ran = rolledBack(tx -> {
            event(tx, 910021, "MEMO");
            tx.insertInto(Tables.JTI_LEDGER, Tables.JTI_LEDGER.LEDGER_ID, Tables.JTI_LEDGER.LEDGER_KIND,
                    Tables.JTI_LEDGER.AMOUNT)
                .values(910021, "MEMO", new BigDecimal("12.50")).execute();
            tx.insertInto(Tables.JTI_EVENT_MEMO, Tables.JTI_EVENT_MEMO.EVENT_ID, Tables.JTI_EVENT_MEMO.EVENT_KIND,
                    Tables.JTI_EVENT_MEMO.MEMO)
                .values(910021, "MEMO", "remember").execute();
            var ledger = new JtiLedgerRecord();
            ledger.set(Tables.JTI_LEDGER.LEDGER_ID, 910021);
            return List.of(call(tx, "memoOnJtiEvent", List.of(eventRow(910021, "MEMO"))),
                call(tx, "memoOnJtiLedger", List.of(ledger)));
        });
        assertThat(ran.get(0).rows().get(0).get("memo")).isEqualTo("remember");
        assertThat(ran.get(1).rows().get(0).get("memo")).isEqualTo("remember");
        assertThat(projected()).as("each base's page answers its own resident field, and the lookup the other")
            .containsExactly("Memo:[amount, memo]", "Memo:[title, memo]");
    }

    @Test
    void aCompositeKeyOverAnEnumColumnIsReadOffThePageRow() throws Exception {
        select(selected("clientId", "AppAccount"));
        var ran = rolledBack(tx -> call(tx, "appAccountOnJtiSubject",
            List.of(subjectRow(2, SubjectKind.APP), subjectRow(3, SubjectKind.PERSON), subjectRow(1, SubjectKind.APP))));
        assertThat(ran.statements()).isEqualTo(1);
        assertThat(ran.rows().get(0).get("client_id")).isEqualTo("reporting-client-002");
        assertThat(ran.rows().get(1)).as("a subject with no app account").isNull();
        assertThat(ran.rows().get(2).get("client_id")).isEqualTo("billing-client-001");
    }

    @Test
    void aSelectionOfPageResidentFieldsAloneRunsNoStatement() throws Exception {
        select(selected("title", "Note"), selected("note", "Badge"));
        var ran = rolledBack(tx -> call(tx, "noteOnJtiEvent", List.of(eventRow(910031, "NOTE"), eventRow(910032, "NOTE"))));
        assertThat(ran.statements()).isZero();
        assertThat(ran.rows()).hasSize(2).containsOnlyNulls();
        assertThat(projected()).isEmpty();
    }

    @Test
    void aPageHoldingNoneOfTheParticipantsRowsRunsNoStatement() throws Exception {
        select(selected("note", "Note"));
        var page = new ArrayList<JtiEventRecord>();
        page.add(null);
        page.add(null);
        var ran = rolledBack(tx -> call(tx, "noteOnJtiEvent", page));
        assertThat(ran.statements()).isZero();
        assertThat(ran.rows()).hasSize(2).containsOnlyNulls();
        assertThat(rolledBack(tx -> call(tx, "noteOnJtiEvent", List.of())).rows()).isEmpty();
    }

    private List<String> pairs(String key) {
        return rows.get(key).key().stream()
            .map(column -> column.column().sqlName() + "=" + column.baseColumn().sqlName()).toList();
    }

    private static void event(DSLContext tx, int id, String kind) {
        tx.insertInto(Tables.JTI_EVENT, Tables.JTI_EVENT.EVENT_ID, Tables.JTI_EVENT.EVENT_KIND, Tables.JTI_EVENT.TITLE)
            .values(id, kind, "event " + id).execute();
    }

    private static JtiEventRecord eventRow(int id, String kind) {
        var r = new JtiEventRecord();
        r.set(Tables.JTI_EVENT.EVENT_ID, id);
        r.set(Tables.JTI_EVENT.EVENT_KIND, kind);
        return r;
    }

    private static JtiSubjectRecord subjectRow(int id, SubjectKind kind) {
        var r = new JtiSubjectRecord();
        r.set(Tables.JTI_SUBJECT.JTI_SUBJECT_ID, id);
        r.set(Tables.JTI_SUBJECT.SUBJECT_KIND, kind);
        return r;
    }

    /** What one lookup answered, and how many statements it ran. */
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
    private static <T> T rolledBack(Function<DSLContext, T> body) {
        try {
            TestDatabase.dsl().transaction(configuration -> {
                throw new RolledBack(body.apply(DSL.using(configuration)));
            });
        } catch (RolledBack e) {
            return (T) e.result;
        }
        throw new AssertionError("the transaction was not rolled back");
    }

    /** Calls the lookup {@code name} on {@code tx}, counting the statements it runs. */
    @SuppressWarnings("unchecked")
    private static Ran call(DSLContext tx, String name, List<? extends Record> page) {
        var statements = new AtomicInteger();
        ExecuteListener counting = new ExecuteListener() {
            @Override
            public void executeStart(ExecuteContext ctx) {
                statements.incrementAndGet();
            }
        };
        var counted = DSL.using(tx.configuration().derive(new DefaultExecuteListenerProvider(counting)));
        DataFetchingEnvironment env = DataFetchingEnvironmentImpl.newDataFetchingEnvironment().build();
        try {
            return new Ran((List<Record>) lookups.get(name).invoke(null, env, counted, page), statements.get());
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

    /** Sets the fetched field's selection, each field under its own name. */
    private static void select(SelectedField... fields) throws Exception {
        var grouped = new LinkedHashMap<String, List<SelectedField>>();
        for (var field : fields) {
            grouped.computeIfAbsent(field.getResultKey(), key -> new ArrayList<>()).add(field);
        }
        occurrences.getField("SELECTION").set(null, grouped);
    }

    /** A selected field of {@code name} on {@code type}, as graphql-java hands one over. */
    private static SelectedField selected(String name, String type) {
        return (SelectedField) Proxy.newProxyInstance(SelectedField.class.getClassLoader(),
            new Class<?>[] {SelectedField.class}, (proxy, method, args) -> switch (method.getName()) {
                case "getName", "getResultKey" -> name;
                case "getObjectTypeNames" -> List.of(type);
                case "toString" -> type + "." + name;
                default -> null;
            });
    }

    /**
     * The selection helper the lookup calls: {@code ownFields} hands back the selection a test set,
     * and {@code restrictTo} keeps the occurrences on the type, as the generated one does. Each
     * projection records the names it was handed in {@code PROJECTED}.
     */
    private static TypeSpec selectionStub() {
        TypeName fieldList = ParameterizedTypeName.get(ClassName.get(List.class), ClassName.get(SelectedField.class));
        TypeName grouped = ParameterizedTypeName.get(ClassName.get(Map.class), ClassName.get(String.class), fieldList);
        TypeName strings = ParameterizedTypeName.get(ClassName.get(List.class), ClassName.get(String.class));
        return TypeSpec.classBuilder("SelectionOccurrences").addModifiers(Modifier.PUBLIC)
            .addField(FieldSpec.builder(grouped, "SELECTION", Modifier.PUBLIC, Modifier.STATIC)
                .initializer("$T.of()", Map.class).build())
            .addField(FieldSpec.builder(strings, "PROJECTED", Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
                .initializer("new $T<>()", ArrayList.class).build())
            .addMethod(MethodSpec.methodBuilder("ownFields").addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(grouped)
                .addParameter(ClassName.get("graphql.schema", "DataFetchingFieldSelectionSet"), "set")
                .addStatement("return SELECTION").build())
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
                    ClassName.get(PACKAGE, "SelectionOccurrences"), type)
                .addStatement("return $T.asList(table.fields())", Arrays.class)
                .build())
            .build();
    }
}
